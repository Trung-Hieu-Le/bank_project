package vn.mini.bank.transfer.infra;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mini.bank.transfer.domain.DailyUsageRepository;

@Repository
@Transactional(propagation = Propagation.MANDATORY)
class JdbcDailyUsageRepository implements DailyUsageRepository {

    private final JdbcClient jdbc;

    JdbcDailyUsageRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public BigDecimal lockAndGet(UUID userId, LocalDate date) {
        jdbc.sql(
                        "INSERT INTO daily_usage (user_id, usage_date, amount) VALUES (:u, :d, 0)"
                                + " ON CONFLICT DO NOTHING")
                .param("u", userId)
                .param("d", date)
                .update();
        return jdbc.sql(
                        "SELECT amount FROM daily_usage WHERE user_id = :u AND usage_date = :d"
                                + " FOR UPDATE")
                .param("u", userId)
                .param("d", date)
                .query(BigDecimal.class)
                .single();
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public BigDecimal used(UUID userId, LocalDate date) {
        return jdbc.sql("SELECT amount FROM daily_usage WHERE user_id = :u AND usage_date = :d")
                .param("u", userId)
                .param("d", date)
                .query(BigDecimal.class)
                .optional()
                .orElse(BigDecimal.ZERO);
    }

    @Override
    public void add(UUID userId, LocalDate date, BigDecimal amount) {
        int n =
                jdbc.sql(
                                "UPDATE daily_usage SET amount = amount + :a"
                                        + " WHERE user_id = :u AND usage_date = :d")
                        .param("a", amount)
                        .param("u", userId)
                        .param("d", date)
                        .update();
        if (n != 1) {
            throw new IllegalStateException("daily_usage row not locked before add");
        }
    }
}
