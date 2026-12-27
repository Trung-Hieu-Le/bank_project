package vn.mini.bank.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.support.AbstractContainerTest;

/** T5: truy vấn tài khoản, khóa theo id, ghi nợ/có, MANDATORY. Dữ liệu giả. */
@SpringBootTest(properties = "iam.bcrypt-cost=4")
class AccountModuleTest extends AbstractContainerTest {

    @Autowired AccountQueries queries;
    @Autowired AccountBalances balances;
    @Autowired JdbcClient jdbc;
    @Autowired TransactionTemplate tx;

    private static int seq = 0;

    private UUID user() {
        UUID id = UUID.randomUUID();
        jdbc.sql(
                        "INSERT INTO app_user (id, phone, password_hash, role)"
                                + " VALUES (:id, :phone, :h, 'CUSTOMER')")
                .param("id", id)
                .param(
                        "phone",
                        "+849"
                                + String.format(
                                        "%08d",
                                        Math.abs(id.getLeastSignificantBits() % 100_000_000L)))
                .param("h", "x".repeat(60))
                .update();
        return id;
    }

    private synchronized UUID account(UUID owner, String balance) {
        UUID id = UUID.randomUUID();
        jdbc.sql(
                        "INSERT INTO account (id, owner_user_id, account_number, balance)"
                                + " VALUES (:id, :o, :n, CAST(:b AS numeric))")
                .param("id", id)
                .param("o", owner)
                .param("n", String.format("5%011d", ++seq + 1000L * (System.nanoTime() % 100000)))
                .param("b", balance)
                .update();
        return id;
    }

    private String numberOf(UUID id) {
        return jdbc.sql("SELECT account_number FROM account WHERE id = :id")
                .param("id", id)
                .query(String.class)
                .single();
    }

    @Test
    void findOwnedOnlyReturnsAccountsOfTheOwner() {
        UUID a = user();
        UUID b = user();
        UUID acc = account(a, "100");
        assertThat(queries.findOwned(acc, a)).isPresent();
        assertThat(queries.findOwned(acc, b)).isEmpty(); // S01: không phân biệt "không phải chủ"
        assertThat(queries.findOwned(UUID.randomUUID(), a)).isEmpty();
        assertThat(queries.findOwned(acc, null)).isEmpty();
    }

    @Test
    void findByNumberReturnsSummaryWithoutBalance() {
        UUID u = user();
        UUID acc = account(u, "5");
        var s = queries.findByNumber(numberOf(acc)).orElseThrow();
        assertThat(s.id()).isEqualTo(acc);
        assertThat(s.ownerId()).isEqualTo(u);
        assertThat(s.active()).isTrue();
        assertThat(s.system()).isFalse();
        assertThat(queries.findByNumber("999999999990")).isEmpty();
        // V4 tạo tài khoản hệ thống EQUITY: tồn tại và được đánh dấu system
        assertThat(queries.findByNumber("000000000000"))
                .get()
                .satisfies(e -> assertThat(e.system()).isTrue());
    }

    @Test
    void lockForUpdateReturnsAccountsOrderedById() {
        UUID u = user();
        UUID a = account(u, "10");
        UUID b = account(u, "20");
        var locked = tx.execute(s -> balances.lockForUpdate(a, b));
        assertThat(locked).hasSize(2);
        assertThat(byteOrder(locked.get(0).id(), locked.get(1).id())).isNegative();
    }

    @Test
    void debitAndCreditMoveBalanceAndOverdraftIsRejected() {
        UUID u = user();
        UUID a = account(u, "100");
        UUID b = account(u, "0");
        tx.executeWithoutResult(s -> {
            balances.debit(a, Money.vnd(60));
            balances.credit(b, Money.vnd(60));
        });
        assertThat(balanceOf(a)).isEqualByComparingTo("40");
        assertThat(balanceOf(b)).isEqualByComparingTo("60");

        assertThatThrownBy(() -> tx.executeWithoutResult(s -> balances.debit(a, Money.vnd(41))))
                .isInstanceOf(InsufficientBalanceException.class);
        assertThat(balanceOf(a)).isEqualByComparingTo("40"); // rollback, không đổi
    }

    @Test
    void balanceChangesAreRejectedOutsideATransaction() {
        UUID a = account(user(), "10");
        assertThatThrownBy(() -> balances.debit(a, Money.vnd(1)))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> balances.lockForUpdate(a, a))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void zeroOrNegativeAmountsAreRejected() {
        UUID a = account(user(), "10");
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> balances.debit(a, Money.vnd(0))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> balances.credit(a, Money.vnd(-5))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void balancesPagesByKeyset() {
        UUID u = user();
        account(u, "1");
        account(u, "2");
        var first = queries.balances(null, 1);
        assertThat(first).hasSize(1);
        var next = queries.balances(first.get(0).id(), 1000);
        assertThat(next)
                .allSatisfy(b -> assertThat(byteOrder(b.id(), first.get(0).id())).isPositive());
        assertThatThrownBy(() -> queries.balances(null, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private java.math.BigDecimal balanceOf(UUID id) {
        return jdbc.sql("SELECT balance FROM account WHERE id = :id")
                .param("id", id)
                .query(java.math.BigDecimal.class)
                .single();
    }

    /**
     * PostgreSQL so uuid theo byte không dấu; {@code UUID.compareTo} của Java so hai nửa 64-bit có
     * dấu nên lệch. Chuỗi hex chữ thường có cùng thứ tự với byte không dấu.
     */
    private static int byteOrder(UUID x, UUID y) {
        return x.toString().compareTo(y.toString());
    }
}
