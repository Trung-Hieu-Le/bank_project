package vn.mini.bank.interbank.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.interbank.domain.BeneficiaryDirectory;
import vn.mini.bank.interbank.domain.InterbankErrorCode;
import vn.mini.bank.interbank.domain.InterbankException;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.support.TestTokens;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.TransferFixtures.Acct;
import vn.mini.bank.transfer.application.OpeningBalanceSeeder;

/** T15 (FR-01, FR-02, FR-12): API cho giao diện, qua chuỗi bảo mật thật. Dữ liệu giả. */
@SpringBootTest(
        properties = {
            "iam.bcrypt-cost=4",
            "interbank.enabled=true",
            "interbank.internal-hmac-key=test-only-key-0123456789-abcdefghij",
            "interbank.inquiry-rate-limit-per-minute=3",
            "transfer.events.kafka-enabled=true",
            "spring.kafka.bootstrap-servers=127.0.0.1:1",
            "spring.kafka.admin.auto-create=false",
            "spring.kafka.listener.auto-startup=false",
            "spring.kafka.producer.properties.max.block.ms=200"
        })
@ActiveProfiles("test")
@AutoConfigureMockMvc
class InterbankCustomerApiTest extends AbstractContainerTest {

    private static final String BENEFICIARY = "1234567890";

    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;
    @Autowired SettleOutbound settle;
    @Autowired ReceiveInbound inbound;
    @MockitoBean BeneficiaryDirectory directory;

    private TransferFixtures fx;
    private UUID user;
    private Acct source;

    @BeforeEach
    void setUp() {
        fx = new TransferFixtures(jdbc, seeder);
        user = fx.user();
        source = fx.account(user, 5_000_000);
        when(directory.accountName(any(), any())).thenReturn("NGUOI NHAN THU");
    }

    private MockHttpServletResponse call(HttpMethod method, String path, UUID as, String body)
            throws Exception {
        var request =
                MockMvcRequestBuilders.request(method, path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body);
        if (as != null) {
            request.header("Authorization", TestTokens.bearer(as, "CUSTOMER"));
        }
        request.header("Idempotency-Key", "key-" + UUID.randomUUID());
        return mvc.perform(request).andReturn().getResponse();
    }

    private static String inquiry(String bank, String account) {
        return "{\"bankCode\":\"%s\",\"accountNumber\":\"%s\"}".formatted(bank, account);
    }

    private MockHttpServletResponse inquire(UUID as, String body) throws Exception {
        return call(HttpMethod.POST, "/interbank/name-inquiry", as, body);
    }

    @Test
    void banksAreListedForSignedInUsersOnly() throws Exception {
        var banks = call(HttpMethod.GET, "/interbank/banks", user, "");

        assertThat(banks.getStatus()).isEqualTo(200);
        assertThat(banks.getContentAsString())
                .isEqualTo(
                        "[{\"code\":\"DEMOB\",\"name\":\"Ngan hang Demo B\"},"
                                + "{\"code\":\"DEMOC\",\"name\":\"Ngan hang Demo C\"}]");
        assertThat(call(HttpMethod.GET, "/interbank/banks", null, "").getStatus()).isEqualTo(401);
    }

    @Test
    void nameInquiryReturnsTheNameAndIsRateLimitedPerUser() throws Exception {
        var found = inquire(user, inquiry("DEMOB", BENEFICIARY));

        assertThat(found.getStatus()).isEqualTo(200);
        assertThat(found.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(json.readTree(found.getContentAsString()).get("accountName").asString())
                .isEqualTo("NGUOI NHAN THU");
        inquire(user, inquiry("DEMOB", BENEFICIARY));
        inquire(user, inquiry("DEMOB", BENEFICIARY));

        // Cửa sổ theo phút: nếu vừa sang phút mới thì lượt đầu còn qua, lượt sau phải bị chặn.
        MockHttpServletResponse limited = inquire(user, inquiry("DEMOB", BENEFICIARY));
        for (int i = 0; i < 3 && limited.getStatus() == 200; i++) {
            limited = inquire(user, inquiry("DEMOB", BENEFICIARY));
        }
        assertThat(limited.getStatus()).isEqualTo(429);
        assertThat(limited.getHeader("Retry-After")).isNotBlank();
        assertThat(limited.getContentAsString()).contains("RATE_LIMITED");
        assertThat(
                        fx.count(
                                "SELECT count(*) FROM audit_log WHERE user_id = ? AND event_type ="
                                        + " 'INTERBANK_RATE_LIMITED'",
                                user))
                .isPositive();
        assertThat(inquire(fx.user(), inquiry("DEMOB", BENEFICIARY)).getStatus()).isEqualTo(200);
    }

    @Test
    void hostileOrAnonymousInquiriesNeverReachThePartner() throws Exception {
        for (String body :
                new String[] {
                    inquiry("DEMOB'--", BENEFICIARY), inquiry("DEMOB", "1 OR 1=1"), "{}"
                }) {
            assertThat(inquire(user, body).getStatus()).as(body).isEqualTo(400);
        }
        assertThat(inquire(null, inquiry("DEMOB", BENEFICIARY)).getStatus()).isEqualTo(401);
        verifyNoInteractions(directory);
    }

    @Test
    void partnerAnswersBecomeStableErrorCodes() throws Exception {
        for (var code :
                List.of(
                        InterbankErrorCode.BENEFICIARY_NOT_FOUND,
                        InterbankErrorCode.BANK_NOT_SUPPORTED,
                        InterbankErrorCode.PARTNER_UNAVAILABLE)) {
            doThrow(new InterbankException(code)).when(directory).accountName(any(), any());

            var response = inquire(fx.user(), inquiry("DEMOB", BENEFICIARY));

            assertThat(response.getStatus()).isEqualTo(code.httpStatus());
            assertThat(response.getContentAsString()).contains(code.name());
        }
        verify(directory, times(3)).accountName(any(), any());
    }

    private UUID order(String amount) throws Exception {
        var created =
                call(
                        HttpMethod.POST,
                        "/interbank/transfers",
                        user,
                        ("{\"sourceAccountId\":\"%s\",\"bankCode\":\"DEMOB\","
                                        + "\"accountNumber\":\"%s\",\"amount\":\"%s\"}")
                                .formatted(source.id(), BENEFICIARY, amount));
        assertThat(created.getStatus()).isEqualTo(202);
        return UUID.fromString(
                json.readTree(created.getContentAsString()).get("transferRef").asString());
    }

    private MockHttpServletResponse history(UUID account, UUID as, int page, int size)
            throws Exception {
        return call(
                HttpMethod.GET,
                "/accounts/%s/transactions?page=%d&size=%d".formatted(account, page, size),
                as,
                "");
    }

    private static String text(JsonNode item, String field) {
        return item.has(field) ? item.get(field).asString() : null;
    }

    private static String describe(JsonNode item) {
        return String.join(
                " ",
                text(item, "type"),
                text(item, "status"),
                text(item, "postingKind"),
                text(item, "direction"),
                text(item, "amount"),
                text(item, "counterpartyMasked"),
                text(item, "bankCode"));
    }

    @Test
    void historyMergesInternalOutboundRefundAndInboundAcrossPages() throws Exception {
        Acct friend = fx.account(fx.user(), 0);
        var internal =
                call(
                        HttpMethod.POST,
                        "/transfers",
                        user,
                        ("{\"sourceAccountId\":\"%s\",\"destinationAccountNumber\":\"%s\","
                                        + "\"amount\":\"1000\"}")
                                .formatted(source.id(), friend.number()));
        assertThat(internal.getStatus()).isEqualTo(200);
        UUID refunded = order("2000");
        settle.settle(refunded, false, "P-" + refunded, "ACCOUNT_REJECTED");
        UUID completed = order("3000");
        settle.settle(completed, true, "P-" + completed, null);
        order("4000");
        inbound.receive(
                new ReceiveInbound.Request(
                        "DEMOC",
                        "T" + UUID.randomUUID().toString().replace("-", ""),
                        source.number(),
                        Money.vnd(5000),
                        null,
                        "NGUOI GUI"));

        List<String> rows = new ArrayList<>();
        List<String> bodies = new ArrayList<>();
        for (int page = 0; page < 4; page++) {
            var response = history(source.id(), user, page, 2);
            assertThat(response.getStatus()).isEqualTo(200);
            bodies.add(response.getContentAsString());
            JsonNode body = json.readTree(response.getContentAsString());
            assertThat(body.get("hasNext").asBoolean()).isEqualTo(page < 3);
            body.get("items")
                    .forEach(item -> {
                        assertThat(item.get("completedAt").asString()).isNotBlank();
                        rows.add(describe(item));
                    });
        }

        assertThat(rows)
                .hasSize(7)
                .startsWith(
                        "INTERBANK COMPLETED ORIGINAL CREDIT 5000 DEMOC DEMOC",
                        "INTERBANK PENDING ORIGINAL DEBIT 4000 ******7890 DEMOB",
                        "INTERBANK COMPLETED ORIGINAL DEBIT 3000 ******7890 DEMOB",
                        "INTERBANK FAILED REVERSAL CREDIT 2000 ******7890 DEMOB",
                        "INTERBANK FAILED ORIGINAL DEBIT 2000 ******7890 DEMOB");
        assertThat(rows.get(5)).startsWith("INTERNAL COMPLETED ORIGINAL DEBIT 1000 ");
        // Số dư mở từ tài khoản hệ thống.
        assertThat(rows.get(6)).startsWith("INTERNAL COMPLETED ORIGINAL CREDIT 5000000 ");
        assertThat(String.join("", bodies))
                .doesNotContain(BENEFICIARY, friend.number(), source.number(), "NGUOI");

        var stranger = history(source.id(), fx.user(), 0, 20);
        assertThat(stranger.getStatus()).isEqualTo(404);
        assertThat(stranger.getContentAsString()).doesNotContain("DEMOB");
    }
}
