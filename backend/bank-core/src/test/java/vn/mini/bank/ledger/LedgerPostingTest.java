package vn.mini.bank.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.ledger.LedgerPosting.Direction;
import vn.mini.bank.ledger.LedgerPosting.Entry;
import vn.mini.bank.ledger.LedgerPosting.PostingKind;
import vn.mini.bank.support.AbstractContainerTest;

/** T6: ghi bút toán cân bằng, từ chối sai, MANDATORY, bất biến. Dữ liệu giả. */
@SpringBootTest(properties = "iam.bcrypt-cost=4")
class LedgerPostingTest extends AbstractContainerTest {

    @Autowired LedgerPosting posting;
    @Autowired JdbcClient jdbc;
    @Autowired TransactionTemplate tx;

    private static int seq = 0;

    private synchronized UUID account() {
        UUID id = UUID.randomUUID();
        jdbc.sql(
                        "INSERT INTO account (id, is_system, account_number, balance)"
                                + " VALUES (:id, true, :n, 0)")
                .param("id", id)
                .param("n", String.format("7%011d", ++seq + 1000L * (System.nanoTime() % 100000)))
                .update();
        return id;
    }

    /** Tạo lệnh COMPLETED tối thiểu giữa hai tài khoản hệ thống để thỏa FK. */
    private UUID transfer(UUID a, UUID b) {
        UUID id = UUID.randomUUID();
        jdbc.sql(
                        "INSERT INTO transfer (id, source_account_id, destination_account_id,"
                                + " destination_number, amount, status, completed_at)"
                                + " VALUES (:id, :a, :b, '000000000000', 100, 'COMPLETED', now())")
                .param("id", id)
                .param("a", a)
                .param("b", b)
                .update();
        return id;
    }

    private static Entry d(UUID acc, long v) {
        return new Entry(acc, Direction.DEBIT, Money.vnd(v));
    }

    private static Entry c(UUID acc, long v) {
        return new Entry(acc, Direction.CREDIT, Money.vnd(v));
    }

    private int count(UUID transferId) {
        return jdbc.sql("SELECT count(*) FROM ledger_entry WHERE transfer_id = :t")
                .param("t", transferId)
                .query(Integer.class)
                .single();
    }

    @Test
    void postsBalancedPair() {
        UUID a = account();
        UUID b = account();
        UUID t = transfer(a, b);
        tx.executeWithoutResult(s -> posting.post(t, List.of(d(a, 100), c(b, 100))));
        assertThat(count(t)).isEqualTo(2);
    }

    @Test
    void rejectsUnbalancedBeforeAnyInsert() {
        UUID a = account();
        UUID b = account();
        UUID t = transfer(a, b);
        assertThatThrownBy(() ->
                        tx.executeWithoutResult(s -> posting.post(t, List.of(d(a, 100), c(b, 99)))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(count(t)).isZero();
    }

    @Test
    void rejectsSingleEntryAndMixedCurrency() {
        UUID a = account();
        UUID b = account();
        UUID t = transfer(a, b);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> posting.post(t, List.of(d(a, 100)))))
                .isInstanceOf(IllegalArgumentException.class);
        Entry usd = new Entry(b, Direction.CREDIT, Money.of("100.00", "USD"));
        assertThatThrownBy(() ->
                        tx.executeWithoutResult(s -> posting.post(t, List.of(d(a, 100), usd))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(count(t)).isZero();
    }

    @Test
    void secondPairForSameTransferIsRejectedByDb() {
        UUID a = account();
        UUID b = account();
        UUID t = transfer(a, b);
        tx.executeWithoutResult(s -> posting.post(t, List.of(d(a, 100), c(b, 100))));
        assertThatThrownBy(() ->
                        tx.executeWithoutResult(s -> posting.post(t, List.of(d(a, 5), c(b, 5)))))
                .hasStackTraceContaining("uq_ledger_transfer_direction");
        assertThat(count(t)).isEqualTo(2);
    }

    @Test
    void rollsBackWithCallerTransaction() {
        UUID a = account();
        UUID b = account();
        UUID t = transfer(a, b);
        tx.executeWithoutResult(s -> {
            posting.post(t, List.of(d(a, 100), c(b, 100)));
            s.setRollbackOnly();
        });
        assertThat(count(t)).isZero();
    }

    @Test
    void requiresCallerTransaction() {
        UUID a = account();
        UUID b = account();
        UUID t = transfer(a, b);
        assertThatThrownBy(() -> posting.post(t, List.of(d(a, 100), c(b, 100))))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void postsAndReversesInterbankTransferOnce() {
        UUID a = account();
        UUID b = account();
        UUID t = UUID.randomUUID();
        jdbc.sql(
                        "INSERT INTO interbank_transfer (id, direction, status, account_id, bank_code,"
                                + " external_account, amount, partner_txn_id, completed_at) VALUES"
                                + " (:id, 'INBOUND', 'COMPLETED', :a, 'DEMOB', '1234567890', 100, :p,"
                                + " now())")
                .param("id", t)
                .param("a", a)
                .param("p", t.toString())
                .update();

        tx.executeWithoutResult(
                s -> posting.postInterbank(t, PostingKind.ORIGINAL, List.of(d(a, 100), c(b, 100))));
        tx.executeWithoutResult(
                s -> posting.postInterbank(t, PostingKind.REVERSAL, List.of(d(b, 100), c(a, 100))));

        assertThatThrownBy(() ->
                        tx.executeWithoutResult(s ->
                                posting.postInterbank(
                                        t, PostingKind.REVERSAL, List.of(d(b, 100), c(a, 100)))))
                .hasStackTraceContaining("uq_ledger_ib");
        assertThat(
                        jdbc.sql(
                                        "SELECT count(*) FROM ledger_entry WHERE"
                                                + " interbank_transfer_id = :t")
                                .param("t", t)
                                .query(Integer.class)
                                .single())
                .isEqualTo(4);
    }
}
