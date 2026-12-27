package vn.mini.bank.interbank;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.json.JsonMapper;
import vn.mini.bank.common.signature.HmacSigner;
import vn.mini.bank.common.signature.HmacVerifier;
import vn.mini.bank.interbank.domain.BeneficiaryDirectory;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.support.TestTokens;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.TransferFixtures.Acct;
import vn.mini.bank.transfer.application.OpeningBalanceSeeder;

/**
 * API lệnh đi qua {@code SecurityFilterChain} thật: xác thực, chéo chủ, input độc hại (S01, S05).
 */
@SpringBootTest(
        properties = {
            "iam.bcrypt-cost=4",
            "interbank.enabled=true",
            "interbank.internal-hmac-key=test-only-key-0123456789-abcdefghij",
            "transfer.events.kafka-enabled=true",
            "spring.kafka.bootstrap-servers=127.0.0.1:1",
            "spring.kafka.admin.auto-create=false",
            "spring.kafka.listener.auto-startup=false",
            "spring.kafka.producer.properties.max.block.ms=200"
        })
@ActiveProfiles("test")
@AutoConfigureMockMvc
class InterbankSecurityApiTest extends AbstractContainerTest {

    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;
    @MockitoBean BeneficiaryDirectory directory;

    private UUID user;
    private Acct source;

    @BeforeEach
    void setUp() {
        var fx = new TransferFixtures(jdbc, seeder);
        user = fx.user();
        source = fx.account(user, 5_000_000);
        when(directory.accountName(any(), any())).thenReturn("NGUOI NHAN THU");
    }

    private MvcResult call(HttpMethod method, String path, UUID as, String key, String body)
            throws Exception {
        var request =
                MockMvcRequestBuilders.request(method, path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body);
        if (as != null) {
            request.header("Authorization", TestTokens.bearer(as, "CUSTOMER"));
        }
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return mvc.perform(request).andReturn();
    }

    private String order(String bank, String account, String amount, String note) {
        return """
        {"sourceAccountId":"%s","bankCode":"%s","accountNumber":"%s","amount":"%s","note":"%s"}
        """
                .formatted(source.id(), bank, account, amount, note);
    }

    private static int status(MvcResult r) {
        return r.getResponse().getStatus();
    }

    @Test
    void createReturnsMaskedAccountAndOwnerCanReadIt() throws Exception {
        var created =
                call(
                        HttpMethod.POST,
                        "/interbank/transfers",
                        user,
                        "key-" + UUID.randomUUID(),
                        order("DEMOB", "1234567890", "150000", "thu"));

        assertThat(status(created)).isEqualTo(202);
        String body = created.getResponse().getContentAsString();
        assertThat(body).contains("******7890").doesNotContain("1234567890");
        String ref = json.readTree(body).get("transferRef").asString();
        assertThat(status(call(HttpMethod.GET, "/interbank/transfers/" + ref, user, null, "")))
                .isEqualTo(200);
        var stranger = new TransferFixtures(jdbc, seeder).user();
        assertThat(status(call(HttpMethod.GET, "/interbank/transfers/" + ref, stranger, null, "")))
                .isEqualTo(404);
        assertThat(
                        status(
                                call(
                                        HttpMethod.POST,
                                        "/interbank/transfers/" + ref + "/confirm",
                                        stranger,
                                        null,
                                        "{\"otp\":\"123456\"}")))
                .isEqualTo(404);
    }

    /** INT-02: chỉ gateway (chữ ký HMAC) đọc được; JWT khách không dùng được. */
    @Test
    void internalOrderApiNeedsGatewaySignature() throws Exception {
        var created =
                call(
                        HttpMethod.POST,
                        "/interbank/transfers",
                        user,
                        "key-" + UUID.randomUUID(),
                        order("DEMOB", "1234567890", "150000", "thu"));
        String ref =
                json.readTree(created.getResponse().getContentAsString())
                        .get("transferRef")
                        .asString();
        String path = "/internal/interbank/transfers/" + ref;
        var signer = new HmacSigner("test-only-key-0123456789-abcdefghij");
        long now = Instant.now().getEpochSecond();

        var signed =
                mvc.perform(
                                MockMvcRequestBuilders.get(path)
                                        .header(HmacSigner.TIMESTAMP_HEADER, Long.toString(now))
                                        .header(
                                                HmacSigner.SIGNATURE_HEADER,
                                                signer.signRequest("GET", path, now, new byte[0])))
                        .andReturn()
                        .getResponse();

        assertThat(signed.getStatus()).isEqualTo(200);
        assertThat(signed.getContentAsString())
                .contains("1234567890", "\"amount\":\"150000\"", "PENDING");
        assertThat(
                        new HmacVerifier(signer, Clock.systemUTC())
                                .verifyResponse(
                                        200,
                                        path,
                                        signed.getHeader(HmacSigner.TIMESTAMP_HEADER),
                                        signed.getHeader(HmacSigner.SIGNATURE_HEADER),
                                        signed.getContentAsByteArray()))
                .isTrue();
        assertThat(status(call(HttpMethod.GET, path, null, null, ""))).isEqualTo(401);
        assertThat(status(call(HttpMethod.GET, path, user, null, ""))).isEqualTo(401);
    }

    @Test
    void anonymousIsRejected() throws Exception {
        assertThat(
                        status(
                                call(
                                        HttpMethod.POST,
                                        "/interbank/transfers",
                                        null,
                                        "key-" + UUID.randomUUID(),
                                        order("DEMOB", "1234567890", "1", ""))))
                .isEqualTo(401);
    }

    @Test
    void hostileInputIsRejectedBeforeAnyOrderExists() throws Exception {
        String[] bodies = {
            order("DEMOB'--", "1234567890", "150000", ""),
            order("DEMOB", "1234567890 OR 1=1", "150000", ""),
            order("DEMOB", "1234567890", "-5", ""),
            order("DEMOB", "1234567890", "1e9", ""),
            order("DEMOB", "1234567890", "150000", "x".repeat(141)),
            order("DEMOB", "1234567890", "150000", "a\\nb")
        };
        for (String body : bodies) {
            var result =
                    call(
                            HttpMethod.POST,
                            "/interbank/transfers",
                            user,
                            "key-" + UUID.randomUUID(),
                            body);
            assertThat(status(result)).as(body).isEqualTo(400);
        }
        var missingKey =
                call(
                        HttpMethod.POST,
                        "/interbank/transfers",
                        user,
                        null,
                        order("DEMOB", "1234567890", "1", ""));
        assertThat(status(missingKey)).isEqualTo(400);
        assertThat(
                        new TransferFixtures(jdbc, seeder)
                                .count(
                                        "SELECT count(*) FROM interbank_transfer WHERE"
                                                + " initiator_user_id = ?",
                                        user))
                .isZero();
    }

    /** DD §2: tra cứu ADMIN chỉ đọc, che số tài khoản, ghi audit; vai trò khác bị từ chối. */
    @Test
    void adminCanLookUpAnyOrderAndOthersCannot() throws Exception {
        var created =
                call(
                        HttpMethod.POST,
                        "/interbank/transfers",
                        user,
                        "key-" + UUID.randomUUID(),
                        order("DEMOB", "1234567890", "150000", "thu"));
        String ref =
                json.readTree(created.getResponse().getContentAsString())
                        .get("transferRef")
                        .asString();
        String path = "/admin/interbank/transfers/" + ref;
        UUID admin = new TransferFixtures(jdbc, seeder).user();
        String audits =
                "SELECT count(*) FROM audit_log WHERE event_type = 'INTERBANK_ADMIN_VIEW'"
                        + " AND user_id = :u AND result = :r";

        assertThat(status(call(HttpMethod.GET, path, null, null, ""))).isEqualTo(401);
        // Kể cả chủ lệnh: vai trò CUSTOMER không dùng được.
        var owner = call(HttpMethod.GET, path, user, null, "");
        assertThat(status(owner)).isEqualTo(403);
        assertThat(owner.getResponse().getContentAsString()).doesNotContain("150000");

        var found = asAdmin(path, admin);
        assertThat(status(found)).isEqualTo(200);
        assertThat(found.getResponse().getContentAsString())
                .contains("\"direction\":\"OUTBOUND\"", "\"status\":\"PENDING\"", "******7890")
                .doesNotContain("1234567890");
        assertThat(found.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(
                        jdbc.sql(audits)
                                .param("u", admin)
                                .param("r", "SUCCESS")
                                .query(Long.class)
                                .single())
                .isEqualTo(1);

        assertThat(status(asAdmin("/admin/interbank/transfers/" + UUID.randomUUID(), admin)))
                .isEqualTo(404);
        assertThat(
                        jdbc.sql(audits)
                                .param("u", admin)
                                .param("r", "FAILURE")
                                .query(Long.class)
                                .single())
                .isEqualTo(1);
    }

    private MvcResult asAdmin(String path, UUID admin) throws Exception {
        return mvc.perform(
                        MockMvcRequestBuilders.get(path)
                                .header("Authorization", TestTokens.bearer(admin, "ADMIN")))
                .andReturn();
    }

    @Test
    void noteWithALoneSurrogateIsRefused() throws Exception {
        var refused =
                call(
                        HttpMethod.POST,
                        "/interbank/transfers",
                        user,
                        "key-" + UUID.randomUUID(),
                        order("DEMOB", "1234567890", "150000", "a\\ud800b"));

        assertThat(status(refused)).isEqualTo(400);
        assertThat(refused.getResponse().getContentAsString()).contains("CONTROL_CHARS");
    }
}
