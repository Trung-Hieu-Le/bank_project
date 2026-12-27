package vn.mini.bank.iam.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.support.TransactionOperations;
import vn.mini.bank.iam.domain.IamErrorCode;
import vn.mini.bank.iam.domain.IamException;
import vn.mini.bank.iam.domain.Role;
import vn.mini.bank.iam.domain.UserAccount;
import vn.mini.bank.iam.domain.UserRepository;
import vn.mini.bank.iam.domain.UserStatus;

/**
 * TC-75: 6 ca của DD §6.4 (cộng ca đua và ca không lộ mật khẩu). Dùng kho giả; dữ liệu là giả. Vùng
 * nhạy cảm (tạo ADMIN).
 */
class SeedAdminInitializerTest {

    private static final String PHONE = "0900000001";
    private static final String E164 = "+84900000001";
    private static final String PASSWORD = "Seedpass99";

    private static class FakeUsers implements UserRepository {
        final List<UserAccount> inserted = new ArrayList<>();
        UserAccount existing;
        boolean raceOnInsert;

        @Override
        public void insert(UserAccount user) {
            if (raceOnInsert) {
                raceOnInsert = false;
                existing = user; // instance khác vừa tạo xong cùng tài khoản
                throw new IamException(IamErrorCode.PHONE_ALREADY_REGISTERED);
            }
            inserted.add(user);
        }

        @Override
        public Optional<UserAccount> findByPhone(String phoneE164) {
            return Optional.ofNullable(existing).filter(u -> u.phone().equals(phoneE164));
        }

        @Override
        public Optional<UserAccount> findById(UUID id) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean updatePasswordHash(UUID id, String expected, String hash, Instant at) {
            throw new UnsupportedOperationException();
        }
    }

    private final FakeUsers users = new FakeUsers();

    private final SecurityEventPublisher events =
            org.mockito.Mockito.mock(SecurityEventPublisher.class);

    private void seed(String phone, String password) {
        new SeedAdminInitializer(
                        users,
                        new BCryptPasswordEncoder(4),
                        Clock.systemUTC(),
                        phone,
                        password,
                        TransactionOperations.withoutTransaction(),
                        events)
                .afterSingletonsInstantiated();
    }

    private static UserAccount account(Role role) {
        return new UserAccount(
                UUID.randomUUID(),
                E164,
                "$2a$04$" + "x".repeat(53),
                role,
                UserStatus.ACTIVE,
                null,
                Instant.now());
    }

    @Test
    void bothEmptyDoesNothing() {
        seed("", "");
        seed(null, null);
        seed("  ", "  ");

        assertThat(users.inserted).isEmpty();
    }

    @Test
    void onlyOneOfTheTwoStopsStartup() {
        assertThatThrownBy(() -> seed(PHONE, "")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> seed("", PASSWORD)).isInstanceOf(IllegalStateException.class);
        assertThat(users.inserted).isEmpty();
    }

    @Test
    void invalidPhoneOrWeakPasswordStopsStartupWithoutPrintingThePassword() {
        assertThatThrownBy(() -> seed("12345", PASSWORD))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining(PASSWORD);
        assertThatThrownBy(() -> seed(PHONE, "short"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining("short1");
        assertThat(users.inserted).isEmpty();
    }

    @Test
    void newPhoneInsertsAnActiveAdminWithABcryptHash() {
        seed(PHONE, PASSWORD);

        assertThat(users.inserted).hasSize(1);
        UserAccount a = users.inserted.get(0);
        assertThat(a.role()).isEqualTo(Role.ADMIN);
        assertThat(a.status()).isEqualTo(UserStatus.ACTIVE);
        assertThat(a.phone()).isEqualTo(E164);
        assertThat(a.passwordHash()).startsWith("$2").doesNotContain(PASSWORD);
        assertThat(new BCryptPasswordEncoder(4).matches(PASSWORD, a.passwordHash())).isTrue();
    }

    @Test
    void existingAdminIsLeftUntouchedAndItsPasswordIsNotChanged() {
        users.existing = account(Role.ADMIN);

        seed(PHONE, PASSWORD);

        assertThat(users.inserted).isEmpty();
        assertThat(users.existing.passwordHash()).startsWith("$2a$04$x");
    }

    @Test
    void existingCustomerIsNeverPromotedAndStartupStops() {
        users.existing = account(Role.CUSTOMER);

        assertThatThrownBy(() -> seed(PHONE, PASSWORD))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("+84")
                .hasMessageNotContaining(PASSWORD)
                .hasMessageNotContaining(E164); // chỉ nêu SĐT đã che
        assertThat(users.inserted).isEmpty();
        assertThat(users.existing.role()).isEqualTo(Role.CUSTOMER);
    }

    @Test
    void anotherInstanceWinningTheRaceCountsAsAlreadyPresent() {
        users.raceOnInsert = true;

        seed(PHONE, PASSWORD); // không ném
        assertThat(users.inserted).isEmpty();
    }

    @Test
    void raceAgainstACustomerStillRefuses() {
        // Instance khác tạo ra CUSTOMER cùng SĐT trong lúc ta chèn.
        var racing =
                new FakeUsers() {
                    @Override
                    public void insert(UserAccount user) {
                        existing = account(Role.CUSTOMER);
                        throw new IamException(IamErrorCode.PHONE_ALREADY_REGISTERED);
                    }
                };

        assertThatThrownBy(() ->
                        new SeedAdminInitializer(
                                        racing,
                                        new BCryptPasswordEncoder(4),
                                        Clock.systemUTC(),
                                        PHONE,
                                        PASSWORD,
                                        TransactionOperations.withoutTransaction(),
                                        events)
                                .afterSingletonsInstantiated())
                .isInstanceOf(IllegalStateException.class);
    }
}
