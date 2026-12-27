package vn.mini.bank.transfer.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.core.EventSerializer;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.common.web.CorrelationIdFilter;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.transfer.TransferCompleted;
import vn.mini.bank.transfer.TransferFixtures;

/**
 * EVT-01 (DD internal-transfer): {@code TransferCompleted} mang {@code correlationId} của request;
 * bản đã lưu trước khi có trường này vẫn đọc lại được.
 */
@SpringBootTest(properties = "iam.bcrypt-cost=4")
class TransferCorrelationIdTest extends AbstractContainerTest {

    @Autowired TransferService service;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;
    @Autowired EventSerializer serializer;

    @AfterEach
    void clear() {
        MDC.remove(CorrelationIdFilter.MDC_KEY);
    }

    @Test
    void storedEventCarriesTheRequestCorrelationId() {
        var fx = new TransferFixtures(jdbc, seeder);
        var src = fx.account(fx.user(), 3_000_000);
        var dst = fx.account(fx.user(), 0);
        MDC.put(CorrelationIdFilter.MDC_KEY, "corr-transfer-1");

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

        String stored =
                jdbc.sql(
                                "SELECT serialized_event FROM event_publication WHERE"
                                        + " serialized_event LIKE :p AND listener_id ="
                                        + " 'notification.transfer-completed'")
                        .param("p", "%" + ref + "%")
                        .query(String.class)
                        .single();
        assertThat(stored).contains("\"correlationId\":\"corr-transfer-1\"");
    }

    @Test
    void publicationSerializedWithoutCorrelationIdStillDeserializes() {
        UUID id = UUID.randomUUID();
        String old =
                ("{\"transferId\":\"%s\",\"sourceAccountId\":\"%s\",\"destinationAccountId\":\"%s\","
                                + "\"amount\":\"1000\",\"currency\":\"VND\","
                                + "\"completedAt\":\"2026-12-01T00:00:00Z\"}")
                        .formatted(id, UUID.randomUUID(), UUID.randomUUID());

        TransferCompleted e = serializer.deserialize(old, TransferCompleted.class);

        assertThat(e.transferId()).isEqualTo(id);
        assertThat(e.amount()).isEqualTo("1000");
    }
}
