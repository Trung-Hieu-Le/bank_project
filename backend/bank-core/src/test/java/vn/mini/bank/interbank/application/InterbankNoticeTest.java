package vn.mini.bank.interbank.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.IncompleteEventPublications;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.interbank.InterbankNotice;
import vn.mini.bank.interbank.domain.BeneficiaryDirectory;
import vn.mini.bank.notification.application.NotificationRecorder;
import vn.mini.bank.realtime.Realtime;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.support.TestTokens;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.TransferFixtures.Acct;
import vn.mini.bank.transfer.application.OpeningBalanceSeeder;

/**
 * T13 (FR-13, F3): thông báo lệnh liên ngân hàng qua event registry, Postgres thật. Dữ liệu giả.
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
class InterbankNoticeTest extends AbstractContainerTest {

    private static final String EXTERNAL = "1234567890";

    private record Row(
            UUID userId,
            String kind,
            String direction,
            BigDecimal amount,
            BigDecimal balanceAfter,
            String note,
            String accountMasked,
            String counterpartyMasked) {}

    @Autowired OutboundTransferService service;
    @Autowired SettleOutbound settle;
    @Autowired ReceiveInbound inbound;
    @Autowired NotificationRecorder recorder;
    @Autowired IncompleteEventPublications incomplete;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;
    @Autowired MockMvc mvc;
    @MockitoBean BeneficiaryDirectory directory;
    @MockitoSpyBean Realtime realtime;

    private TransferFixtures fx;
    private UUID user;
    private Acct account;

    @BeforeEach
    void setUp() {
        fx = new TransferFixtures(jdbc, seeder);
        user = fx.user();
        account = fx.account(user, 1_000_000);
        when(directory.accountName(any(), any())).thenReturn("NGUOI NHAN THU");
    }

    private UUID order(long amount) {
        return service.create(
                        new CreateOutboundCommand(
                                user,
                                "key-" + UUID.randomUUID(),
                                account.id(),
                                "DEMOB",
                                EXTERNAL,
                                Money.vnd(amount),
                                "thu",
                                "127.0.0.1"))
                .transfer()
                .id();
    }

    private List<Row> rows(UUID ref) {
        return jdbc.sql(
                        "SELECT * FROM notification WHERE interbank_transfer_id = :r"
                                + " ORDER BY occurred_at, kind")
                .param("r", ref)
                .query((rs, n) ->
                        new Row(
                                rs.getObject("user_id", UUID.class),
                                rs.getString("kind"),
                                rs.getString("direction"),
                                rs.getBigDecimal("amount"),
                                rs.getBigDecimal("balance_after"),
                                rs.getString("note"),
                                rs.getString("account_masked"),
                                rs.getString("counterparty_masked")))
                .list();
    }

    private List<Row> awaitRows(UUID ref, int expected) {
        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(rows(ref)).hasSize(expected));
        return rows(ref);
    }

    private String masked() {
        return "********" + account.number().substring(account.number().length() - 4);
    }

    @Test
    void completedOrderNotifiesTheDebitOnce() {
        UUID ref = order(100_000);
        assertThat(rows(ref)).isEmpty(); // chưa có kết quả thì chưa báo

        settle.settle(ref, true, "P-1", null);
        settle.settle(ref, true, "P-1", null);

        Row row = awaitRows(ref, 1).get(0);
        assertThat(row.userId()).isEqualTo(user);
        assertThat(row.kind()).isEqualTo("SENT");
        assertThat(row.direction()).isEqualTo("DEBIT");
        assertThat(row.amount()).isEqualByComparingTo("100000");
        assertThat(row.balanceAfter()).isNull();
        assertThat(row.note()).isEqualTo("thu");
        assertThat(row.accountMasked()).isEqualTo(masked());
        assertThat(row.counterpartyMasked()).isEqualTo("DEMOB ******7890");
        verify(realtime, timeout(5000)).notificationsChanged(user);
        assertThat(
                        jdbc.sql(
                                        "SELECT serialized_event FROM event_publication WHERE"
                                                + " listener_id = 'notification.interbank-notice'"
                                                + " AND serialized_event LIKE :r")
                                .param("r", "%" + ref + "%")
                                .query(String.class)
                                .list())
                .allSatisfy(event -> assertThat(event).doesNotContain(EXTERNAL, account.number()));
    }

    @Test
    void refundedOrderShowsBothTheDebitAndTheRefund() {
        UUID ref = order(100_000);

        settle.settle(ref, false, "P-2", "ACCOUNT_REJECTED");
        settle.settle(ref, false, "P-2", "ACCOUNT_REJECTED");

        List<Row> rows = awaitRows(ref, 2);
        assertThat(rows).extracting(Row::kind).containsExactly("SENT", "REFUNDED");
        assertThat(rows).extracting(Row::direction).containsExactly("DEBIT", "CREDIT");
        assertThat(rows.get(1).balanceAfter()).isEqualByComparingTo("1000000");
    }

    @Test
    void acceptedInboundNotifiesTheReceiverAndRejectedOneDoesNot() {
        String txn = "N" + UUID.randomUUID().toString().replace("-", "");
        var request =
                new ReceiveInbound.Request(
                        "DEMOC", txn, account.number(), Money.vnd(5_000), "luong", "NGUOI GUI");
        inbound.receive(request);
        inbound.receive(request);
        UUID ref =
                jdbc.sql("SELECT id FROM interbank_transfer WHERE partner_txn_id = ?")
                        .param(txn)
                        .query(UUID.class)
                        .single();

        Row row = awaitRows(ref, 1).get(0);
        assertThat(row.userId()).isEqualTo(user);
        assertThat(row.kind()).isEqualTo("RECEIVED");
        assertThat(row.direction()).isEqualTo("CREDIT");
        assertThat(row.balanceAfter()).isEqualByComparingTo("1005000");
        assertThat(row.accountMasked()).isEqualTo(masked());
        assertThat(row.counterpartyMasked()).isEqualTo("DEMOC");

        var rejected =
                new ReceiveInbound.Request(
                        "DEMOC", txn + "x", "999999999999", Money.vnd(5_000), null, null);
        inbound.receive(rejected);
        assertThat(
                        fx.count(
                                "SELECT count(*) FROM event_publication p JOIN interbank_transfer t"
                                        + " ON p.serialized_event LIKE '%' || t.id || '%' WHERE"
                                        + " t.partner_txn_id = ?",
                                txn + "x"))
                .isZero();
    }

    @Test
    void redeliveredNoticeIsIgnoredAndAFailedOneIsResubmitted() {
        var notice =
                new InterbankNotice(
                        order(1_000),
                        user,
                        account.id(),
                        InterbankNotice.Kind.SENT,
                        "1000",
                        null,
                        masked(),
                        "DEMOB ******7890",
                        null,
                        Instant.now(),
                        null);
        recorder.record(notice);
        recorder.record(notice);
        assertThat(rows(notice.ref())).hasSize(1);

        doThrow(new DataAccessResourceFailureException("down"))
                .when(realtime)
                .notificationsChanged(user);
        UUID ref = order(2_000);
        settle.settle(ref, true, "P-3", null);
        verify(realtime, timeout(20_000)).notificationsChanged(user);
        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(unfinished(ref)).isEqualTo(1));
        assertThat(rows(ref)).isEmpty(); // lỗi thì rollback cả dòng thông báo

        doCallRealMethod().when(realtime).notificationsChanged(user);
        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> {
                    incomplete.resubmitIncompletePublications(
                            p -> p.getEvent() instanceof InterbankNotice n && n.ref().equals(ref));
                    assertThat(rows(ref)).hasSize(1);
                });
    }

    private long unfinished(UUID ref) {
        return fx.count(
                "SELECT count(*) FROM event_publication WHERE listener_id ="
                        + " 'notification.interbank-notice' AND completion_date IS NULL AND"
                        + " serialized_event LIKE ?",
                "%" + ref + "%");
    }

    @Test
    void onlyTheOwnerSeesInterbankNotificationsThroughTheApi() throws Exception {
        UUID ref = order(100_000);
        settle.settle(ref, false, null, null);
        awaitRows(ref, 2);

        String mine = list(user);
        assertThat(mine)
                .contains(ref.toString(), "\"kind\":\"REFUNDED\"", "\"kind\":\"SENT\"")
                .doesNotContain(EXTERNAL, account.number());

        UUID stranger = fx.user();
        assertThat(list(stranger)).doesNotContain(ref.toString());
        UUID id =
                jdbc.sql("SELECT id FROM notification WHERE interbank_transfer_id = ? LIMIT 1")
                        .param(ref)
                        .query(UUID.class)
                        .single();
        assertThat(
                        mvc.perform(
                                        MockMvcRequestBuilders.post(
                                                        "/notifications/" + id + "/read")
                                                .header(
                                                        "Authorization",
                                                        TestTokens.bearer(stranger, "CUSTOMER")))
                                .andReturn()
                                .getResponse()
                                .getStatus())
                .isEqualTo(404);
    }

    private String list(UUID as) throws Exception {
        return mvc.perform(
                        MockMvcRequestBuilders.get("/notifications")
                                .header("Authorization", TestTokens.bearer(as, "CUSTOMER")))
                .andReturn()
                .getResponse()
                .getContentAsString();
    }
}
