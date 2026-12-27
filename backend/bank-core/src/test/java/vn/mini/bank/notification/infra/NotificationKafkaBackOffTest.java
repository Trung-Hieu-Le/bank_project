package vn.mini.bank.notification.infra;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.util.backoff.BackOffExecution;
import vn.mini.bank.common.error.PermanentFailureException;

/** DB gián đoạn không được đẩy tin sang DLT (mất thông báo); lỗi khác vẫn dùng 3 lần mặc định. */
class NotificationKafkaBackOffTest {

    @Test
    void aDatabaseOutageKeepsBeingRetried() {
        for (var outage :
                new Exception[] {
                    new RuntimeException(new DataAccessResourceFailureException("db down")),
                    new RuntimeException(new CannotCreateTransactionException("no connection"))
                }) {
            var execution = NotificationKafkaConfig.backOffFor(outage).start();
            long last = 0;
            for (int i = 0; i < 100; i++) {
                last = execution.nextBackOff();
                assertThat(last).isNotEqualTo(BackOffExecution.STOP);
            }
            assertThat(last).isEqualTo(30_000L);
        }
    }

    @Test
    void aFailureMarkedPermanentIsNotRetriedForever() {
        var failure =
                new RuntimeException(
                        new PermanentFailureException(new DataAccessResourceFailureException("x")));

        assertThat(NotificationKafkaConfig.backOffFor(failure)).isNull();
    }

    @Test
    void otherFailuresKeepTheDefaultBackOff() {
        assertThat(NotificationKafkaConfig.backOffFor(new RuntimeException("bug"))).isNull();
        assertThat(
                        NotificationKafkaConfig.backOffFor(
                                new RuntimeException(new DataIntegrityViolationException("bad"))))
                .isNull();
    }
}
