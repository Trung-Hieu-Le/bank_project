package vn.mini.bank.transfer.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.sql.Connection;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.TransferFixtures.Acct;
import vn.mini.bank.transfer.domain.TransferErrorCode;
import vn.mini.bank.transfer.domain.TransferException;

/**
 * TRF-M1: xem lệnh có ghi audit độc lập chỉ được dùng một kết nối tại một thời điểm (DD §6.1). Pool
 * 2, test giữ một kết nối: nếu đường đọc cần thêm kết nối thứ hai thì sẽ hết hạn chờ.
 */
@SpringBootTest(
        properties = {
            "iam.bcrypt-cost=4",
            "spring.datasource.hikari.maximum-pool-size=2",
            "spring.datasource.hikari.connection-timeout=2000"
        })
class TransferViewAuditPoolTest extends AbstractContainerTest {

    @Autowired TransferService service;
    @Autowired TransferQueryService queries;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;
    @Autowired DataSource dataSource;

    TransferFixtures fx;
    Acct src;
    UUID ref;

    @BeforeEach
    void setUp() {
        fx = new TransferFixtures(jdbc, seeder);
        src = fx.account(fx.user(), 5_000_000);
        Acct dst = fx.account(fx.user(), 0);
        ref =
                service.create(
                                new CreateTransferCommand(
                                        src.owner(),
                                        "key-" + UUID.randomUUID(),
                                        src.id(),
                                        dst.number(),
                                        Money.vnd(100_000),
                                        "test",
                                        "203.0.113.5"))
                        .view()
                        .transferRef();
    }

    @Test
    void adminViewNeedsOnlyOneConnection() throws Exception {
        UUID caller = fx.user();
        try (Connection busy = dataSource.getConnection()) {
            assertThat(queries.adminGet(ref, caller, "203.0.113.5").transferRef()).isEqualTo(ref);
        }
        assertThat(audits("TRANSFER_ADMIN_VIEW")).isEqualTo(1);
    }

    @Test
    void foreignViewNeedsOnlyOneConnectionAndStillAudits() throws Exception {
        UUID caller = fx.user();
        try (Connection busy = dataSource.getConnection()) {
            var e =
                    catchThrowableOfType(
                            TransferException.class, () -> queries.get(ref, caller, "203.0.113.5"));
            assertThat(e).isNotNull();
            assertThat(e.code()).isEqualTo(TransferErrorCode.TRANSFER_NOT_FOUND);
        }
        assertThat(audits("TRANSFER_ACCESS_DENIED")).isEqualTo(1);
    }

    private long audits(String type) {
        return fx.count(
                "SELECT count(*) FROM audit_log WHERE event_type = ? AND transfer_id = ?",
                type,
                ref);
    }
}
