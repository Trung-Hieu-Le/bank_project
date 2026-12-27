package vn.mini.bank.interbank.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.InvalidDataAccessResourceUsageException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;

/** Chỉ lỗi tạm được thử lại mãi ở listener kết quả. */
class InterbankResultRetryTest {

    @Test
    void transientAndConnectionFailuresAreRetried() {
        assertThat(
                        new RuntimeException[] {
                            new CannotAcquireLockException("lock"),
                            new QueryTimeoutException("slow"),
                            new RecoverableDataAccessException("reconnect"),
                            new DataAccessResourceFailureException("down"),
                            new CannotCreateTransactionException("no connection"),
                            new TransactionSystemException("commit")
                        })
                .allMatch(InterbankResultConsumer::recoverable);
    }

    @Test
    void postgresLockTimeoutIsRetriedAlthoughSpringCannotClassifyIt() {
        assertThat(InterbankResultConsumer.recoverable(uncategorized("55P03"))).isTrue();
        assertThat(InterbankResultConsumer.recoverable(uncategorized("P0001"))).isFalse();
    }

    private static UncategorizedSQLException uncategorized(String sqlState) {
        return new UncategorizedSQLException("t", "sql", new SQLException("x", sqlState));
    }

    @Test
    void permanentDatabaseFailuresAreNot() {
        assertThat(
                        new RuntimeException[] {
                            new DataIntegrityViolationException("constraint"),
                            new InvalidDataAccessResourceUsageException("bad sql"),
                            new TransactionSystemException(
                                    "commit", new DataIntegrityViolationException("deferred"))
                        })
                .noneMatch(InterbankResultConsumer::recoverable);
    }
}
