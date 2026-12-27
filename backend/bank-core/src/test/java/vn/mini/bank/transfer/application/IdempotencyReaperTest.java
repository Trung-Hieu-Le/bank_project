package vn.mini.bank.transfer.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mini.bank.common.idempotency.IdempotencyStore;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.transfer.TransferFixtures;

/** T8c: reaper hoàn tất bản ghi treo đã gắn lệnh, xóa bản ghi treo chưa gắn. Dữ liệu giả. */
@SpringBootTest(properties = "iam.bcrypt-cost=4")
class IdempotencyReaperTest extends AbstractContainerTest {

    @Autowired TransferService service;
    @Autowired IdempotencyReaper reaper;
    @Autowired IdempotencyStore store;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;

    private void age(UUID user, String key) {
        jdbc.sql(
                        "UPDATE idempotency_record SET created_at = now() - interval '1 hour'"
                                + " WHERE principal_id = :p AND idempotency_key = :k")
                .param("p", user)
                .param("k", key)
                .update();
    }

    @Test
    void completesStaleRecordThatHasAttachedOrder() {
        var fx = new TransferFixtures(jdbc, seeder);
        UUID user = fx.user();
        var src = fx.account(user, 2_000_000);
        var dst = fx.account(fx.user(), 0);
        String key = "key-" + UUID.randomUUID();
        var r =
                service.create(
                        new CreateTransferCommand(
                                user, key, src.id(), dst.number(), Money.vnd(1000), null, "x"));
        // giả lập crash trước bước complete: bản ghi quay về IN_PROGRESS, ref vẫn gắn
        jdbc.sql(
                        "UPDATE idempotency_record SET state = 'IN_PROGRESS', http_status = NULL,"
                                + " response_body = NULL WHERE principal_id = :p"
                                + " AND idempotency_key = :k")
                .param("p", user)
                .param("k", key)
                .update();
        age(user, key);

        reaper.scheduled(); // đúng đường chạy nền (M1 của review)

        var rec = store.find(user, key).orElseThrow();
        assertThat(rec.state()).isEqualTo(IdempotencyStore.State.DONE);
        assertThat(rec.httpStatus()).isEqualTo(200);
        assertThat(rec.transferRef()).isEqualTo(r.view().transferRef());
        assertThat(fx.balance(src.id())).isEqualByComparingTo("1999000");
    }

    @Test
    void deletesStaleUnattachedButKeepsFreshOnes() {
        UUID user = new TransferFixtures(jdbc, seeder).user();
        String stale = "key-" + UUID.randomUUID();
        String fresh = "key-" + UUID.randomUUID();
        store.reserve(user, stale, "h", UUID.randomUUID(), Duration.ofHours(1));
        store.reserve(user, fresh, "h", UUID.randomUUID(), Duration.ofHours(1));
        age(user, stale);

        reaper.sweep();

        assertThat(store.find(user, stale)).isEmpty();
        assertThat(store.find(user, fresh)).isPresent();
    }
}
