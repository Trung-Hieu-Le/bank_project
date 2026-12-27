package vn.mini.bank;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

/**
 * Kiểm tra ranh giới module (CLAUDE.md: Kiến trúc). Fail khi module truy cập nội bộ module khác.
 */
class ModularityTests {

    @Test
    void declaresExpectedModules() {
        var names =
                ApplicationModules.of(BankCoreApplication.class).stream()
                        .map(m -> m.getIdentifier().toString())
                        .toList();
        assertThat(names).contains("iam", "account", "ledger", "transfer", "notification");
    }

    @Test
    void verifiesModuleStructure() {
        ApplicationModules.of(BankCoreApplication.class).verify();
    }
}
