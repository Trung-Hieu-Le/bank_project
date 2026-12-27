package vn.mini.bank.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mini.bank.ledger.application.ReconciliationJob;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.application.OpeningBalanceSeeder;

/** T17 (FR-17): cố ý làm lệch số dư → job báo, audit {@code BALANCE_MISMATCH}, không tự sửa. */
@SpringBootTest(properties = "iam.bcrypt-cost=4")
class ReconciliationJobTest extends AbstractContainerTest {

    @Autowired ReconciliationJob job;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;

    @Test
    void detectsTamperedBalanceAndDoesNotFixIt() {
        var fx = new TransferFixtures(jdbc, seeder);
        var a = fx.account(fx.user(), 1_000_000);
        var clean = fx.account(fx.user(), 2_000_000);
        assertThat(job.run()).extracting(m -> m.accountId()).doesNotContain(a.id(), clean.id());

        jdbc.sql("UPDATE account SET balance = balance + 7 WHERE id = :id")
                .param("id", a.id())
                .update();
        try {
            var found = job.run();
            assertThat(found)
                    .extracting(m -> m.accountId())
                    .contains(a.id())
                    .doesNotContain(clean.id());
            var m =
                    found.stream()
                            .filter(x -> x.accountId().equals(a.id()))
                            .findFirst()
                            .orElseThrow();
            assertThat(m.balance()).isEqualByComparingTo("1000007");
            assertThat(m.ledgerSum()).isEqualByComparingTo("1000000");
            assertThat(
                            fx.count(
                                    "SELECT count(*) FROM audit_log WHERE event_type ="
                                            + " 'BALANCE_MISMATCH' AND user_id IS NULL AND detail LIKE ?",
                                    "account=" + a.id() + "%"))
                    .isGreaterThanOrEqualTo(1);
            assertThat(fx.balance(a.id())).isEqualByComparingTo("1000007");
        } finally {
            jdbc.sql("UPDATE account SET balance = balance - 7 WHERE id = :id")
                    .param("id", a.id())
                    .update();
        }
        assertThat(job.run()).extracting(m -> m.accountId()).doesNotContain(a.id());
    }
}
