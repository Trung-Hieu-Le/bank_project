package vn.mini.bank.transfer.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.transfer.TransferFixtures;

/**
 * ADR-0012 (sửa 2026-12-24): Kafka tắt (mặc định) thì KHÔNG tạo publication gửi Kafka, chỉ có
 * publication của listener trong process. Không còn hàng chờ tăng mãi trong {@code
 * event_publication}.
 */
@SpringBootTest(properties = "iam.bcrypt-cost=4")
class TransferOutboxWithoutKafkaTest extends AbstractContainerTest {

    @Autowired TransferService service;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;

    @Test
    void completedTransferCreatesNoKafkaPublicationWhenKafkaIsOff() {
        var fx = new TransferFixtures(jdbc, seeder);
        var src = fx.account(fx.user(), 3_000_000);
        var dst = fx.account(fx.user(), 0);

        UUID ref =
                service.create(
                                new CreateTransferCommand(
                                        src.owner(),
                                        "key-" + UUID.randomUUID(),
                                        src.id(),
                                        dst.number(),
                                        Money.vnd(1_000_000),
                                        "test",
                                        "203.0.113.5"))
                        .view()
                        .transferRef();

        assertThat(
                        fx.count(
                                "SELECT count(*) FROM event_publication WHERE serialized_event"
                                        + " LIKE ? AND listener_id <> "
                                        + "'notification.transfer-completed'",
                                "%" + ref + "%"))
                .isZero();
        assertThat(
                        fx.count(
                                "SELECT count(*) FROM event_publication WHERE serialized_event"
                                        + " LIKE ? AND listener_id = "
                                        + "'notification.transfer-completed'",
                                "%" + ref + "%"))
                .isEqualTo(1);
    }
}
