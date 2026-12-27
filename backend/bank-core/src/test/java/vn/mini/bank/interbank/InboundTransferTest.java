package vn.mini.bank.interbank;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import vn.mini.bank.account.AccountBalances;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.common.signature.HmacSigner;
import vn.mini.bank.common.signature.HmacVerifier;
import vn.mini.bank.interbank.application.CreateOutboundCommand;
import vn.mini.bank.interbank.application.OutboundTransferService;
import vn.mini.bank.interbank.domain.BeneficiaryDirectory;
import vn.mini.bank.interbank.domain.InterbankTransfer;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.support.TestTokens;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.TransferFixtures.Acct;
import vn.mini.bank.transfer.application.OpeningBalanceSeeder;

/** T11 (FR-09, NFR-03): lệnh đến qua chuỗi bảo mật thật và Postgres thật. Dữ liệu giả. */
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
class InboundTransferTest extends AbstractContainerTest {

    private static final String PATH = "/internal/interbank/inbound";
    private static final String KEY = "test-only-key-0123456789-abcdefghij";
    private static final String CLEARING = "00000000-0000-4000-8000-000000000002";

    @Autowired MockMvc mvc;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;
    @Autowired DataSource dataSource;
    @Autowired OutboundTransferService outbound;
    @MockitoBean BeneficiaryDirectory directory;
    @MockitoSpyBean AccountBalances balances;

    private final HmacSigner signer = new HmacSigner(KEY);
    private TransferFixtures fx;
    private UUID user;
    private Acct dest;

    @BeforeEach
    void setUp() {
        fx = new TransferFixtures(jdbc, seeder);
        user = fx.user();
        dest = fx.account(user, 1_000_000);
    }

    private static String txn() {
        return "T" + UUID.randomUUID().toString().replace("-", "");
    }

    private static String body(String txn, String account, String amount) {
        return ("{\"bankCode\":\"DEMOB\",\"partnerTxnId\":\"%s\",\"accountNumber\":\"%s\","
                        + "\"amount\":\"%s\",\"note\":\"thu nghiem\",\"senderName\":\"NGUOI GUI\"}")
                .formatted(txn, account, amount);
    }

    private MockHttpServletResponse send(String body, String timestamp, String signature)
            throws Exception {
        var request =
                MockMvcRequestBuilders.post(PATH)
                        .contentType("application/json")
                        .content(body.getBytes(StandardCharsets.UTF_8));
        if (timestamp != null) {
            request.header(HmacSigner.TIMESTAMP_HEADER, timestamp)
                    .header(HmacSigner.SIGNATURE_HEADER, signature);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private String sign(HmacSigner with, long at, String body) {
        return with.signRequest("POST", PATH, at, body.getBytes(StandardCharsets.UTF_8));
    }

    private MockHttpServletResponse signed(String body) throws Exception {
        long now = Instant.now().getEpochSecond();
        return send(body, Long.toString(now), sign(signer, now, body));
    }

    private long orders(String txn) {
        return fx.count("SELECT count(*) FROM interbank_transfer WHERE partner_txn_id = ?", txn);
    }

    private long entries(String txn) {
        return fx.count(
                "SELECT count(*) FROM ledger_entry e JOIN interbank_transfer t ON t.id ="
                        + " e.interbank_transfer_id WHERE t.partner_txn_id = ?",
                txn);
    }

    private long audits(String txn, String type) {
        return fx.count(
                "SELECT count(*) FROM audit_log a JOIN interbank_transfer t ON t.id ="
                        + " a.interbank_transfer_id WHERE t.partner_txn_id = ? AND a.event_type = ?",
                txn,
                type);
    }

    private BigDecimal clearing() {
        return fx.balance(UUID.fromString(CLEARING));
    }

    @Test
    void acceptedOnceWithBalancedEntriesAuditAndNoDailyUsage() throws Exception {
        String txn = txn();
        BigDecimal clearing = clearing();

        var first = signed(body(txn, dest.number(), "200000"));
        var again = signed(body(txn, dest.number(), "200000"));

        assertThat(first.getStatus()).isEqualTo(200);
        assertThat(first.getContentAsString()).isEqualTo("{\"result\":\"ACCEPTED\"}");
        assertThat(again.getContentAsString()).isEqualTo(first.getContentAsString());
        assertThat(
                        new HmacVerifier(signer, java.time.Clock.systemUTC())
                                .verifyResponse(
                                        200,
                                        PATH,
                                        first.getHeader(HmacSigner.TIMESTAMP_HEADER),
                                        first.getHeader(HmacSigner.SIGNATURE_HEADER),
                                        first.getContentAsByteArray()))
                .isTrue();
        assertThat(fx.balance(dest.id())).isEqualByComparingTo("1200000");
        assertThat(clearing()).isEqualByComparingTo(clearing.subtract(new BigDecimal("200000")));
        assertThat(orders(txn)).isEqualTo(1);
        assertThat(entries(txn)).isEqualTo(2);
        assertThat(
                        fx.count(
                                "SELECT coalesce(sum(CASE e.direction WHEN 'D' THEN e.amount ELSE"
                                        + " -e.amount END), 0)::bigint FROM ledger_entry e JOIN"
                                        + " interbank_transfer t ON t.id = e.interbank_transfer_id"
                                        + " WHERE t.partner_txn_id = ?",
                                txn))
                .isZero();
        assertThat(audits(txn, "INTERBANK_RECEIVED")).isEqualTo(1);
        assertThat(
                        jdbc.sql(
                                        "SELECT a.detail FROM audit_log a JOIN interbank_transfer t"
                                                + " ON t.id = a.interbank_transfer_id WHERE"
                                                + " t.partner_txn_id = ?")
                                .param(txn)
                                .query(String.class)
                                .single())
                .startsWith("DEMOB ")
                .doesNotContain(dest.number());
        assertThat(fx.count("SELECT count(*) FROM daily_usage WHERE user_id = ?", user)).isZero();
    }

    @Test
    void concurrentDuplicatesCreditOnce() throws Exception {
        String txn = txn();
        String body = body(txn, dest.number(), "50000");
        var responses = concurrently(8, i -> body);

        assertThat(responses)
                .allSatisfy(r -> {
                    assertThat(r.getStatus()).isEqualTo(200);
                    assertThat(r.getContentAsString()).contains("ACCEPTED");
                });
        assertThat(fx.balance(dest.id())).isEqualByComparingTo("1050000");
        assertThat(orders(txn)).isEqualTo(1);
        assertThat(entries(txn)).isEqualTo(2);
        assertThat(audits(txn, "INTERBANK_RECEIVED")).isEqualTo(1);
    }

    /** Cùng mã, hai nội dung chạy song song: đúng một nội dung thắng, nội dung kia bị từ chối. */
    @Test
    void concurrentDifferentContentUnderOneTxnIdCreditsOnlyOneOfThem() throws Exception {
        String txn = txn();
        Acct other = fx.account(fx.user(), 0);
        var responses =
                concurrently(
                        8, i -> body(txn, i % 2 == 0 ? dest.number() : other.number(), "50000"));

        assertThat(responses).filteredOn(r -> r.getStatus() == 200).hasSize(4);
        assertThat(responses).filteredOn(r -> r.getStatus() == 409).hasSize(4);
        assertThat(fx.balance(dest.id()).add(fx.balance(other.id())))
                .isEqualByComparingTo("1050000");
        assertThat(orders(txn)).isEqualTo(1);
        assertThat(entries(txn)).isEqualTo(2);
    }

    private interface Bodies {
        String get(int i);
    }

    private List<MockHttpServletResponse> concurrently(int n, Bodies bodies) throws Exception {
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(n)) {
            var futures = new ArrayList<Future<MockHttpServletResponse>>();
            for (int i = 0; i < n; i++) {
                String body = bodies.get(i);
                futures.add(
                        pool.submit(() -> {
                            start.await();
                            return signed(body);
                        }));
            }
            start.countDown();
            var out = new ArrayList<MockHttpServletResponse>();
            for (var f : futures) {
                out.add(f.get());
            }
            return out;
        }
    }

    @Test
    void anOrderExactlyAtTheCapIsCredited() throws Exception {
        String txn = txn();

        var response = signed(body(txn, dest.number(), "500000000"));

        assertThat(response.getContentAsString()).contains("ACCEPTED");
        assertThat(fx.balance(dest.id())).isEqualByComparingTo("501000000");
        assertThat(entries(txn)).isEqualTo(2);
    }

    @Test
    void anOrderOverTheCapIsRejectedRememberedAndWritesNoEntries() throws Exception {
        String txn = txn();
        String order = body(txn, dest.number(), "500000001");
        BigDecimal clearingBefore = clearing();

        var first = signed(order);
        var again = signed(order);

        assertThat(first.getStatus()).isEqualTo(200);
        assertThat(first.getContentAsString()).contains("REJECTED", "AMOUNT_LIMIT_EXCEEDED");
        assertThat(again.getStatus()).isEqualTo(200);
        assertThat(again.getContentAsString()).isEqualTo(first.getContentAsString());
        assertThat(orders(txn)).isEqualTo(1);
        assertThat(entries(txn)).isZero();
        assertThat(audits(txn, "INTERBANK_REJECTED_INBOUND")).isEqualTo(1);
        assertThat(fx.balance(dest.id())).isEqualByComparingTo("1000000");
        assertThat(clearing()).isEqualByComparingTo(clearingBefore);
    }

    @Test
    void sameTxnIdWithDifferentContentIsRefusedAndFlagged() throws Exception {
        String txn = txn();
        signed(body(txn, dest.number(), "1000"));
        Acct other = fx.account(fx.user(), 0);

        for (String changed :
                new String[] {
                    body(txn, dest.number(), "2000"),
                    body(txn, other.number(), "1000"),
                    body(txn, dest.number(), "1000").replace("thu nghiem", "khac"),
                    body(txn, dest.number(), "1000").replace("NGUOI GUI", "NGUOI KHAC")
                }) {
            var reply = signed(changed);
            assertThat(reply.getStatus()).as(changed).isEqualTo(409);
            assertThat(reply.getContentAsString()).contains("REF_CONFLICT");
        }

        assertThat(fx.balance(dest.id())).isEqualByComparingTo("1001000");
        assertThat(fx.balance(other.id())).isEqualByComparingTo("0");
        assertThat(entries(txn)).isEqualTo(2);
        assertThat(audits(txn, "INTERBANK_INBOUND_MISMATCH")).isEqualTo(4);
    }

    /** Cùng mã giao dịch nhưng ngân hàng gửi khác là một lệnh khác. */
    @Test
    void txnIdIsScopedByBank() throws Exception {
        String txn = txn();
        signed(body(txn, dest.number(), "1000"));
        signed(body(txn, dest.number(), "1000").replace("DEMOB", "DEMOC"));

        assertThat(fx.balance(dest.id())).isEqualByComparingTo("1002000");
        assertThat(orders(txn)).isEqualTo(2);
    }

    @Test
    void invalidDestinationIsRejectedRememberedAndWritesNoEntries() throws Exception {
        Acct closed = fx.account(fx.user(), 0);
        jdbc.sql("UPDATE account SET status = 'CLOSED' WHERE id = ?").param(closed.id()).update();
        var systemNumbers =
                jdbc.sql("SELECT account_number FROM account WHERE is_system")
                        .query(String.class)
                        .list();
        assertThat(systemNumbers).contains("000000000001");
        BigDecimal clearing = clearing();

        var cases = new ArrayList<String[]>();
        cases.add(new String[] {closed.number(), "ACCOUNT_REJECTED"});
        cases.add(new String[] {"999999999999", "BENEFICIARY_NOT_FOUND"});
        cases.add(new String[] {"1234567", "BENEFICIARY_NOT_FOUND"});
        systemNumbers.forEach(n -> cases.add(new String[] {n, "BENEFICIARY_NOT_FOUND"}));
        for (String[] c : cases) {
            String txn = txn();
            var reply = signed(body(txn, c[0], "1000"));

            assertThat(reply.getStatus()).isEqualTo(200);
            assertThat(reply.getContentAsString())
                    .isEqualTo("{\"result\":\"REJECTED\",\"reasonCode\":\"" + c[1] + "\"}");
            assertThat(signed(body(txn, c[0], "1000")).getContentAsString())
                    .isEqualTo(reply.getContentAsString());
            assertThat(orders(txn)).isEqualTo(1);
            assertThat(entries(txn)).isZero();
            assertThat(audits(txn, "INTERBANK_REJECTED_INBOUND")).isEqualTo(1);
        }
        assertThat(clearing()).isEqualByComparingTo(clearing);
        assertThat(fx.balance(closed.id())).isEqualByComparingTo("0");
    }

    @Test
    void aRejectedTxnStaysRejectedAfterTheAccountIsReopened() throws Exception {
        String txn = txn();
        jdbc.sql("UPDATE account SET status = 'CLOSED' WHERE id = ?").param(dest.id()).update();
        signed(body(txn, dest.number(), "1000"));
        jdbc.sql("UPDATE account SET status = 'ACTIVE' WHERE id = ?").param(dest.id()).update();

        assertThat(signed(body(txn, dest.number(), "1000")).getContentAsString())
                .contains("REJECTED");
        assertThat(fx.balance(dest.id())).isEqualByComparingTo("1000000");
    }

    @Test
    void unsignedWrongKeyStaleOrTamperedCallsWriteNothing() throws Exception {
        String txn = txn();
        String body = body(txn, dest.number(), "1000");
        long now = Instant.now().getEpochSecond();
        var partner = new HmacSigner("test-only-partner-key-0123456789abcdef");

        assertThat(send(body, null, null).getStatus()).isEqualTo(401);
        assertThat(send(body, "" + now, sign(partner, now, body)).getStatus()).isEqualTo(401);
        long stale = now - 600;
        assertThat(send(body, "" + stale, sign(signer, stale, body)).getStatus()).isEqualTo(401);
        assertThat(
                        send(body(txn, dest.number(), "9000"), "" + now, sign(signer, now, body))
                                .getStatus())
                .isEqualTo(401);
        var jwt =
                mvc.perform(
                                MockMvcRequestBuilders.post(PATH)
                                        .header("Authorization", TestTokens.bearer(user, "ADMIN"))
                                        .contentType("application/json")
                                        .content(body))
                        .andReturn()
                        .getResponse();
        assertThat(jwt.getStatus()).isEqualTo(401);

        assertThat(orders(txn)).isZero();
        assertThat(fx.balance(dest.id())).isEqualByComparingTo("1000000");
    }

    @Test
    void invalidFieldsAndOversizedBodiesWriteNothing() throws Exception {
        String txn = txn();
        String good = body(txn, dest.number(), "1000");
        String[] bad = {
            body(txn, dest.number(), "0"),
            body(txn, dest.number(), "-5"),
            body(txn, dest.number(), "1.5"),
            body(txn, dest.number(), "1e9"),
            body(txn, dest.number(), "1000000000000000"),
            body(txn, "12ab567890", "1000"),
            body("bad id'--", dest.number(), "1000"),
            body("x".repeat(65), dest.number(), "1000"),
            good.replace("DEMOB", "demo b"),
            good.replace("thu nghiem", "x".repeat(141)),
            good.replace("thu nghiem", "a\\u0000b"),
            good.replace("NGUOI GUI", "x".repeat(101)),
            "{\"bankCode\":\"DEMOB\"}",
            "not-json"
        };
        for (String body : bad) {
            assertThat(signed(body).getStatus()).as(body).isEqualTo(400);
        }
        assertThat(signed(good.replace("thu nghiem", "x".repeat(5000))).getStatus()).isEqualTo(413);

        assertThat(
                        fx.count(
                                "SELECT count(*) FROM interbank_transfer WHERE account_id = ?",
                                dest.id()))
                .isZero();
        assertThat(orders(txn)).isZero();
        assertThat(fx.balance(dest.id())).isEqualByComparingTo("1000000");
    }

    /** R10: đi qua chuỗi bảo mật thật; dồn dập cũng không quá một dòng mỗi phút. */
    @Test
    void invalidSignaturesAreAuditedWithoutFloodingTheTable() throws Exception {
        String count = "SELECT count(*) FROM audit_log WHERE event_type = ?";
        long before = fx.count(count, "INTERBANK_SIGNATURE_INVALID");

        for (int i = 0; i < 20; i++) {
            assertThat(send(body(txn(), dest.number(), "1000"), null, null).getStatus())
                    .isEqualTo(401);
        }

        long after = fx.count(count, "INTERBANK_SIGNATURE_INVALID");
        assertThat(after - before).isLessThanOrEqualTo(1);
        assertThat(after).isPositive();
    }

    /** R14: hỏng sau khi đã chèn lệnh và bút toán thì không còn gì; gửi lại thì ghi có một lần. */
    @Test
    void failureWhileBookingRollsBackTheOrderRow() throws Exception {
        String txn = txn();
        BigDecimal clearing = clearing();
        AccountBalances spy = AopTestUtils.getUltimateTargetObject(balances);
        doThrow(new DataAccessResourceFailureException("down"))
                .when(spy)
                .credit(eq(dest.id()), any());
        try {
            assertThat(signed(body(txn, dest.number(), "1000")).getStatus()).isEqualTo(503);
            assertThat(orders(txn)).isZero();
            assertThat(fx.balance(dest.id())).isEqualByComparingTo("1000000");
            assertThat(clearing()).isEqualByComparingTo(clearing);
        } finally {
            reset(spy);
        }

        assertThat(signed(body(txn, dest.number(), "1000")).getContentAsString())
                .contains("ACCEPTED");
        assertThat(fx.balance(dest.id())).isEqualByComparingTo("1001000");
        assertThat(entries(txn)).isEqualTo(2);
    }

    /** R14: tiền đến và chuyển đi cùng tài khoản chạy song song, không deadlock, không mất tiền. */
    @Test
    void inboundRacingOutboundFromTheSameAccountKeepsBalancesExact() throws Exception {
        when(directory.accountName(any(), any())).thenReturn("NGUOI NHAN THU");
        BigDecimal clearing = clearing();
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(8)) {
            var futures = new ArrayList<Future<Integer>>();
            for (int i = 0; i < 8; i++) {
                boolean in = i % 2 == 0;
                futures.add(
                        pool.submit(() -> {
                            start.await();
                            if (in) {
                                return signed(body(txn(), dest.number(), "3000")).getStatus();
                            }
                            var sent =
                                    outbound.create(
                                            new CreateOutboundCommand(
                                                    user,
                                                    "key-" + UUID.randomUUID(),
                                                    dest.id(),
                                                    "DEMOB",
                                                    "1234567890",
                                                    Money.vnd(1000),
                                                    null,
                                                    "127.0.0.1"));
                            return sent.transfer().status() == InterbankTransfer.Status.PENDING
                                    ? 200
                                    : 0;
                        }));
            }
            start.countDown();
            for (var f : futures) {
                assertThat(f.get()).isEqualTo(200);
            }
        }
        assertThat(fx.balance(dest.id())).isEqualByComparingTo("1008000");
        assertThat(clearing()).isEqualByComparingTo(clearing.subtract(new BigDecimal("8000")));
    }

    /** R15: chờ khóa quá hạn là lỗi tạm: 503, không ghi gì, gửi lại thì được. */
    @Test
    void lockTimeoutAnswers503AndTheRetrySucceeds() throws Exception {
        String txn = txn();
        try (var connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (var lock =
                    connection.prepareStatement("SELECT 1 FROM account WHERE id = ? FOR UPDATE")) {
                lock.setObject(1, dest.id());
                lock.executeQuery();

                var reply = signed(body(txn, dest.number(), "1000"));

                assertThat(reply.getStatus()).isEqualTo(503);
                assertThat(reply.getContentAsString()).contains("SERVICE_UNAVAILABLE");
                assertThat(orders(txn)).isZero();
            } finally {
                connection.rollback();
            }
        }
        assertThat(signed(body(txn, dest.number(), "1000")).getStatus()).isEqualTo(200);
        assertThat(fx.balance(dest.id())).isEqualByComparingTo("1001000");
    }

    @Test
    void nonVndDestinationIsRejected() throws Exception {
        Acct dollars = fx.account(fx.user(), 0);
        jdbc.sql("UPDATE account SET currency = 'USD' WHERE id = ?").param(dollars.id()).update();
        String txn = txn();

        assertThat(signed(body(txn, dollars.number(), "1000")).getContentAsString())
                .isEqualTo("{\"result\":\"REJECTED\",\"reasonCode\":\"ACCOUNT_REJECTED\"}");
        assertThat(entries(txn)).isZero();
        assertThat(fx.balance(dollars.id())).isEqualByComparingTo("0");
    }

    /** R15: surrogate lẻ không lưu được: 400 ngay; cặp hợp lệ (emoji) vẫn nhận. */
    @Test
    void loneSurrogatesAreRefusedButPairsAreAccepted() throws Exception {
        for (String field : new String[] {"thu nghiem", "NGUOI GUI"}) {
            for (String broken : new String[] {"a\\ud800b", "a\\udc00"}) {
                String txn = txn();
                var reply = signed(body(txn, dest.number(), "1000").replace(field, broken));
                assertThat(reply.getStatus()).as(broken).isEqualTo(400);
                assertThat(orders(txn)).isZero();
            }
        }
        String txn = txn();
        var reply =
                signed(body(txn, dest.number(), "1000").replace("thu nghiem", "\\ud83d\\ude00"));
        assertThat(reply.getStatus()).isEqualTo(200);
    }

    /** API lấy lệnh đi của gateway không trả lệnh đến. */
    @Test
    void inboundOrdersAreNotReadableAsOutboundOrders() throws Exception {
        String txn = txn();
        signed(body(txn, dest.number(), "1000"));
        String path =
                "/internal/interbank/transfers/"
                        + jdbc.sql("SELECT id FROM interbank_transfer WHERE partner_txn_id = ?")
                                .param(txn)
                                .query(UUID.class)
                                .single();
        long now = Instant.now().getEpochSecond();

        var reply =
                mvc.perform(
                                MockMvcRequestBuilders.get(path)
                                        .header(HmacSigner.TIMESTAMP_HEADER, Long.toString(now))
                                        .header(
                                                HmacSigner.SIGNATURE_HEADER,
                                                signer.signRequest("GET", path, now, new byte[0])))
                        .andReturn()
                        .getResponse();

        assertThat(reply.getStatus()).isEqualTo(404);
    }
}
