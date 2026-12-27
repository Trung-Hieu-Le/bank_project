package vn.mini.bank.transfer;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.transfer.application.OpeningBalanceSeeder;

/** Dữ liệu giả cho test transfer: người dùng, tài khoản, số dư mở (qua seeder thật). */
public final class TransferFixtures {

    public record Acct(UUID id, String number, UUID owner) {}

    private static final AtomicLong SEQ = new AtomicLong(System.nanoTime() % 1_000_000_000L);

    private final JdbcClient jdbc;
    private final OpeningBalanceSeeder seeder;

    public TransferFixtures(JdbcClient jdbc, OpeningBalanceSeeder seeder) {
        this.jdbc = jdbc;
        this.seeder = seeder;
    }

    public UUID user() {
        UUID id = UUID.randomUUID();
        jdbc.sql(
                        "INSERT INTO app_user (id, phone, password_hash, role)"
                                + " VALUES (:id, :phone, :h, 'CUSTOMER')")
                .param("id", id)
                .param(
                        "phone",
                        "+849" + String.format("%08d", SEQ.incrementAndGet() % 100_000_000L))
                .param("h", "x".repeat(60))
                .update();
        return id;
    }

    /** Tài khoản VND của {@code owner} với số dư mở {@code balance} (0 = không seed). */
    public Acct account(UUID owner, long balance) {
        UUID id = UUID.randomUUID();
        String number = String.format("8%011d", SEQ.incrementAndGet());
        jdbc.sql(
                        "INSERT INTO account (id, owner_user_id, account_number)"
                                + " VALUES (:id, :o, :n)")
                .param("id", id)
                .param("o", owner)
                .param("n", number)
                .update();
        if (balance > 0) {
            seeder.seed(number, Money.vnd(balance));
        }
        return new Acct(id, number, owner);
    }

    public BigDecimal balance(UUID accountId) {
        return jdbc.sql("SELECT balance FROM account WHERE id = :id")
                .param("id", accountId)
                .query(BigDecimal.class)
                .single();
    }

    public long count(String sql, Object... params) {
        var spec = jdbc.sql(sql);
        for (int i = 0; i < params.length; i++) {
            spec = spec.param(i + 1, params[i]);
        }
        return spec.query(Long.class).single();
    }
}
