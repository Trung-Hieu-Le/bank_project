package vn.mini.bank.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.mini.bank.transfer.domain.RequestHash;

class RequestHashTest {

    private static final UUID A = UUID.fromString("7d6f0a1e-0000-4000-8000-000000000001");

    @Test
    void sameContentSameHash() {
        assertThat(RequestHash.of(A, "000000000002", "1500", "hi"))
                .isEqualTo(RequestHash.of(A, "000000000002", "1500", "hi"))
                .hasSize(64);
    }

    @Test
    void noteIsTrimmedAndNullEqualsEmpty() {
        assertThat(RequestHash.of(A, "000000000002", "1500", "  hi "))
                .isEqualTo(RequestHash.of(A, "000000000002", "1500", "hi"));
        assertThat(RequestHash.of(A, "000000000002", "1500", null))
                .isEqualTo(RequestHash.of(A, "000000000002", "1500", ""));
    }

    @Test
    void anyFieldChangesHash() {
        String base = RequestHash.of(A, "000000000002", "1500", "hi");
        assertThat(RequestHash.of(UUID.randomUUID(), "000000000002", "1500", "hi"))
                .isNotEqualTo(base);
        assertThat(RequestHash.of(A, "000000000003", "1500", "hi")).isNotEqualTo(base);
        assertThat(RequestHash.of(A, "000000000002", "1501", "hi")).isNotEqualTo(base);
        assertThat(RequestHash.of(A, "000000000002", "1500", "ho")).isNotEqualTo(base);
    }

    @Test
    void lengthPrefixPreventsBoundaryAmbiguity() {
        assertThat(RequestHash.of(A, "000000000002", "15", "00x"))
                .isNotEqualTo(RequestHash.of(A, "000000000002", "1500", "x"));
    }
}
