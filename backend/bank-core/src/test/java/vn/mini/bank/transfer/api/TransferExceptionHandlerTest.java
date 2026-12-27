package vn.mini.bank.transfer.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import vn.mini.bank.transfer.domain.TransferErrorCode;
import vn.mini.bank.transfer.domain.TransferException;

/** DD §4: RATE_LIMITED/TRANSFER_LOCKED có retryAfterSeconds trong body và header Retry-After. */
class TransferExceptionHandlerTest {

    private final TransferExceptionHandler handler = new TransferExceptionHandler();

    @Test
    void rateLimitedCarriesRetryAfterInBodyAndHeader() {
        var res = handler.handle(new TransferException(TransferErrorCode.RATE_LIMITED, 42));
        assertThat(res.getStatusCode().value()).isEqualTo(429);
        assertThat(res.getHeaders().getFirst("Retry-After")).isEqualTo("42");
        assertThat(res.getBody().retryAfterSeconds()).isEqualTo(42L);
    }

    @Test
    void errorWithoutRetryHasNoRetryAfter() {
        var res = handler.handle(new TransferException(TransferErrorCode.INSUFFICIENT_FUNDS));
        assertThat(res.getHeaders().containsHeader("Retry-After")).isFalse();
        assertThat(res.getBody().retryAfterSeconds()).isNull();
    }
}
