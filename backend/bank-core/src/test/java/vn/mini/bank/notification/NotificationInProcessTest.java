package vn.mini.bank.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static vn.mini.bank.notification.NotificationTestSupport.awaitRows;
import static vn.mini.bank.notification.NotificationTestSupport.rows;
import static vn.mini.bank.notification.NotificationTestSupport.seedTransferOf;
import static vn.mini.bank.notification.NotificationTestSupport.transfer;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.TransferFixtures.Acct;
import vn.mini.bank.transfer.application.OpeningBalanceSeeder;
import vn.mini.bank.transfer.application.TransferService;
import vn.mini.bank.transfer.domain.TransferStatus;

/**
 * DD notification T5, T9, T10, T14: lỗi ghi thông báo không ảnh hưởng tiền, retrier phát lại đúng
 * publication trong process, sự kiện cũ, log không lộ dữ liệu. Lỗi được tiêm bằng trigger trên DB
 * test. Dữ liệu giả.
 */
@SpringBootTest(
        properties = {
            "iam.bcrypt-cost=4",
            "transfer.events.retry-interval-seconds=1",
            "transfer.events.retry-older-than-seconds=1"
        })
class NotificationInProcessTest extends AbstractContainerTest {

    static final String LISTENER = "notification.transfer-completed";

    @Autowired TransferService service;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;

    TransferFixtures fx;
    Acct src;
    Acct dst;

    @BeforeEach
    void setUp() {
        fx = new TransferFixtures(jdbc, seeder);
        src = fx.account(fx.user(), 7_654_321);
        dst = fx.account(fx.user(), 0);
    }

    @Test
    void failureLeavesTransferCompletedAndIsRetriedWithoutLeakingData() {
        String note = "secret-note-" + UUID.randomUUID();
        failInsertsWithNote(note);
        var logs = new ListAppender<ILoggingEvent>();
        logs.list = new CopyOnWriteArrayList<>();
        var root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        logs.start();
        root.addAppender(logs);
        try {
            var result = transfer(service, src, dst, 1_000_000, note);
            UUID ref = result.view().transferRef();
            assertThat(result.view().status()).isEqualTo(TransferStatus.COMPLETED);
            await().atMost(Duration.ofSeconds(20))
                    .untilAsserted(() -> assertThat(attempts(ref, true)).isGreaterThanOrEqualTo(1));
            assertThat(rows(jdbc, ref)).isEmpty();
            assertThat(fx.balance(src.id())).isEqualByComparingTo("6654321");

            allowInserts();

            var rows = awaitRows(jdbc, ref, 2);
            assertThat(rows.get(0).balanceAfter()).isEqualByComparingTo("6654321");
            await().atMost(Duration.ofSeconds(20))
                    .untilAsserted(() -> assertThat(incomplete(ref, true)).isZero());
            // Kafka tắt: không tạo publication gửi Kafka (ADR-0012 sửa 2026-12-24)
            assertThat(incomplete(ref, false)).isZero();
        } finally {
            allowInserts();
            root.detachAppender(logs);
        }
        assertThat(logs.list).isNotEmpty();
        assertThat(logs.list)
                .extracting(NotificationInProcessTest::fullText)
                .allSatisfy(line ->
                        assertThat(line)
                                .doesNotContain(note, src.number(), dst.number(), "6654321"));
    }

    @Test
    void publicationSavedBeforeTheNewFieldsIsStillDelivered() {
        UUID ref = seedTransferOf(jdbc, src.id());
        String old =
                ("{\"transferId\":\"%s\",\"sourceAccountId\":\"%s\",\"destinationAccountId\":\"%s\","
                                + "\"amount\":\"1000\",\"currency\":\"VND\","
                                + "\"completedAt\":\"2026-12-01T00:00:00Z\"}")
                        .formatted(ref, src.id(), dst.id());
        jdbc.sql(
                        "INSERT INTO event_publication (id, listener_id, event_type,"
                                + " serialized_event, publication_date, status,"
                                + " completion_attempts) VALUES (:id, :l,"
                                + " 'vn.mini.bank.transfer.TransferCompleted', :e,"
                                + " now() - interval '1 hour', 'FAILED', 1)")
                .param("id", UUID.randomUUID())
                .param("l", LISTENER)
                .param("e", old)
                .update();

        var rows = awaitRows(jdbc, ref, 2);

        assertThat(rows)
                .allSatisfy(r -> {
                    assertThat(r.balanceAfter()).isNull();
                    assertThat(r.note()).isNull();
                    assertThat(r.amount()).isEqualByComparingTo("1000");
                });
    }

    private long attempts(UUID ref, boolean inProcess) {
        return count("coalesce(sum(completion_attempts), 0)", ref, inProcess, "");
    }

    private long incomplete(UUID ref, boolean inProcess) {
        return count("count(*)", ref, inProcess, " AND completion_date IS NULL");
    }

    private long count(String select, UUID ref, boolean inProcess, String extra) {
        return jdbc.sql(
                        "SELECT "
                                + select
                                + " FROM event_publication WHERE serialized_event LIKE :p AND"
                                + " listener_id "
                                + (inProcess ? "=" : "<>")
                                + " :l"
                                + extra)
                .param("p", "%" + ref + "%")
                .param("l", LISTENER)
                .query(Long.class)
                .single();
    }

    private void failInsertsWithNote(String note) {
        jdbc.sql(
                        "CREATE OR REPLACE FUNCTION test_fail_notification() RETURNS trigger AS"
                                + " $$ BEGIN RAISE EXCEPTION 'injected failure'; END $$"
                                + " LANGUAGE plpgsql")
                .update();
        // note do test sinh (UUID), không phải input ngoài
        jdbc.sql(
                        "CREATE TRIGGER test_fail_notification BEFORE INSERT ON notification FOR"
                                + " EACH ROW WHEN (NEW.note = '"
                                + note
                                + "') EXECUTE FUNCTION test_fail_notification()")
                .update();
    }

    private void allowInserts() {
        jdbc.sql("DROP TRIGGER IF EXISTS test_fail_notification ON notification").update();
    }

    private static String fullText(ILoggingEvent e) {
        var text = new StringBuilder(e.getFormattedMessage());
        for (IThrowableProxy t = e.getThrowableProxy(); t != null; t = t.getCause()) {
            text.append('\n').append(t.getMessage());
        }
        if (e.getKeyValuePairs() != null) {
            List.copyOf(e.getKeyValuePairs()).forEach(kv -> text.append(' ').append(kv.value));
        }
        return text.toString();
    }
}
