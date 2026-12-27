package vn.mini.bank.transfer.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** T4b: bảng mã lỗi khớp DD §4 (HTTP status, mã làm lệnh FAILED vừa cột error_code). */
class TransferErrorCodeTest {

    @Test
    void httpStatusesMatchDesign() {
        assertThat(TransferErrorCode.IDEMPOTENCY_KEY_INVALID.httpStatus()).isEqualTo(400);
        assertThat(TransferErrorCode.OTP_INVALID.httpStatus()).isEqualTo(400);
        assertThat(TransferErrorCode.TRANSFER_NOT_FOUND.httpStatus()).isEqualTo(404);
        assertThat(TransferErrorCode.REQUEST_IN_PROGRESS.httpStatus()).isEqualTo(409);
        assertThat(TransferErrorCode.IDEMPOTENCY_KEY_REUSED.httpStatus()).isEqualTo(422);
        assertThat(TransferErrorCode.INSUFFICIENT_FUNDS.httpStatus()).isEqualTo(422);
        assertThat(TransferErrorCode.TRANSFER_LOCKED.httpStatus()).isEqualTo(423);
        assertThat(TransferErrorCode.RATE_LIMITED.httpStatus()).isEqualTo(429);
        assertThat(TransferErrorCode.SERVICE_UNAVAILABLE.httpStatus()).isEqualTo(503);
    }

    @Test
    void onlyBusinessFailuresFailTheOrder() {
        assertThat(
                        Arrays.stream(TransferErrorCode.values())
                                .filter(TransferErrorCode::failsOrder)
                                .map(Enum::name))
                .containsExactlyInAnyOrder(
                        "INSUFFICIENT_FUNDS",
                        "PER_TRANSFER_LIMIT_EXCEEDED",
                        "DAILY_LIMIT_EXCEEDED",
                        "SOURCE_ACCOUNT_INACTIVE",
                        "DESTINATION_NOT_AVAILABLE",
                        "SAME_ACCOUNT",
                        "CURRENCY_MISMATCH",
                        "OTP_EXPIRED");
    }

    @Test
    void failureCodesFitTheErrorCodeColumn() {
        for (TransferErrorCode c : TransferErrorCode.values()) {
            assertThat(c.name().length()).as(c.name()).isLessThanOrEqualTo(40);
        }
    }
}
