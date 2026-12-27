package vn.mini.bank.iam.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mini.bank.iam.domain.AccountLockedException;
import vn.mini.bank.iam.domain.AttemptResult;
import vn.mini.bank.iam.domain.IamErrorCode;
import vn.mini.bank.iam.domain.IamException;
import vn.mini.bank.iam.domain.Role;
import vn.mini.bank.iam.domain.RotateResult;
import vn.mini.bank.iam.domain.SessionStore;
import vn.mini.bank.iam.domain.SessionStoreUnavailableException;
import vn.mini.bank.iam.domain.UserAccount;
import vn.mini.bank.iam.domain.UserRepository;
import vn.mini.bank.iam.domain.UserStatus;

/**
 * Thứ tự và tính fail-closed của {@code login} (TC-41 phần xác định, TC-45 phần xác định, TC-74 mức
 * đơn vị). Dùng đối tượng giả; mật khẩu và băm là giá trị giả.
 */
class AuthServiceLoginTest {

    private static final String PHONE = "0900000001";
    private static final String E164 = "+84900000001";
    private static final String PASSWORD = "Abcdef12";

    /** Đếm số lần so khớp bcrypt thật sự được chạy. */
    private static final class CountingEncoder implements PasswordEncoder {
        private final PasswordEncoder delegate = new BCryptPasswordEncoder(4);
        final AtomicInteger matches = new AtomicInteger();

        @Override
        public String encode(CharSequence raw) {
            return delegate.encode(raw);
        }

        @Override
        public boolean matches(CharSequence raw, String encoded) {
            matches.incrementAndGet();
            return delegate.matches(raw, encoded);
        }
    }

    private static final class FakeUsers implements UserRepository {
        UserAccount user;
        final AtomicInteger lookups = new AtomicInteger();

        @Override
        public void insert(UserAccount u) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean updatePasswordHash(
                UUID id, String expected, String hash, java.time.Instant at) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<UserAccount> findById(UUID id) {
            return Optional.ofNullable(user).filter(u -> u.id().equals(id));
        }

        @Override
        public Optional<UserAccount> findByPhone(String phoneE164) {
            lookups.incrementAndGet();
            return Optional.ofNullable(user).filter(u -> u.phone().equals(phoneE164));
        }
    }

    private static final class FakeStore implements SessionStore {
        AttemptResult next = new AttemptResult.Acquired(1);
        RuntimeException acquireFails;
        RuntimeException createFails;
        int cleared;
        int created;

        @Override
        public void createSession(String tokenHash, UUID userId, Duration ttl) {
            if (createFails != null) {
                throw createFails;
            }
            created++;
        }

        @Override
        public RotateResult rotate(String o, String n, Duration ttl) {
            throw new UnsupportedOperationException();
        }

        @Override
        public RotateResult revoke(String tokenHash) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void revokeAll(UUID userId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public AttemptResult acquireAttempt(String key, int max, Duration w, Duration l) {
            if (acquireFails != null) {
                throw acquireFails;
            }
            return next;
        }

        @Override
        public void clearFailures(String key) {
            cleared++;
        }
    }

    private final CountingEncoder encoder = new CountingEncoder();
    private final FakeUsers users = new FakeUsers();
    private final FakeStore store = new FakeStore();
    private final AtomicInteger issued = new AtomicInteger();
    private AuthService service;

    @BeforeEach
    void setUp() {
        users.user =
                new UserAccount(
                        UUID.randomUUID(),
                        E164,
                        encoder.encode(PASSWORD),
                        Role.CUSTOMER,
                        UserStatus.ACTIVE,
                        null,
                        java.time.Instant.now());
        encoder.matches.set(0);
        TokenIssuer tokens =
                (id, role) -> {
                    issued.incrementAndGet();
                    return "access";
                };
        service =
                new AuthService(
                        users,
                        encoder,
                        (TransactionTemplate) null,
                        Clock.systemUTC(),
                        store,
                        tokens,
                        new AuthSettings(
                                5,
                                Duration.ofMinutes(15),
                                Duration.ofMinutes(15),
                                Duration.ofDays(14)),
                        org.mockito.Mockito.mock(SecurityEventPublisher.class));
        encoder.matches.set(0); // constructor đã băm một hash giả; chưa phải lần so khớp
    }

    private IamErrorCode loginExpectingError(String phone, String password) {
        return catchIam(() -> service.login(new LoginCommand(phone, password)));
    }

    private static IamErrorCode catchIam(Runnable r) {
        try {
            r.run();
        } catch (IamException e) {
            return e.code();
        }
        throw new AssertionError("expected IamException");
    }

    @Test
    void successIssuesTokensAndClearsFailures() {
        var r = service.login(new LoginCommand(PHONE, PASSWORD));
        assertThat(r.accessToken()).isEqualTo("access");
        assertThat(r.refreshToken()).hasSize(43);
        assertThat(store.created).isEqualTo(1);
        assertThat(store.cleared).isEqualTo(1);
    }

    @Test
    void unknownPhoneStillRunsExactlyOneBcryptCompare() {
        users.user = null;
        assertThat(loginExpectingError(PHONE, PASSWORD))
                .isEqualTo(IamErrorCode.INVALID_CREDENTIALS);
        assertThat(encoder.matches.get()).isEqualTo(1);
    }

    @Test
    void wrongPasswordRunsExactlyOneBcryptCompareAndGivesTheSameError() {
        assertThat(loginExpectingError(PHONE, "Wrong1234"))
                .isEqualTo(IamErrorCode.INVALID_CREDENTIALS);
        assertThat(encoder.matches.get()).isEqualTo(1);
    }

    @Test
    void disabledUserCannotLogInEvenWithTheRightPassword() {
        users.user =
                new UserAccount(
                        users.user.id(),
                        E164,
                        users.user.passwordHash(),
                        Role.CUSTOMER,
                        UserStatus.DISABLED,
                        null,
                        users.user.createdAt());
        assertThat(loginExpectingError(PHONE, PASSWORD))
                .isEqualTo(IamErrorCode.INVALID_CREDENTIALS);
        assertThat(encoder.matches.get()).isEqualTo(1);
        assertThat(issued.get()).isZero();
    }

    @Test
    void lockedRequestRunsNoBcryptAndNoDatabaseLookup() {
        store.next = new AttemptResult.Locked(Duration.ofSeconds(30));
        assertThatThrownBy(() -> service.login(new LoginCommand(PHONE, PASSWORD)))
                .isInstanceOf(AccountLockedException.class);
        assertThat(encoder.matches.get()).isZero();
        assertThat(users.lookups.get()).isZero();
        assertThat(issued.get()).isZero();
    }

    @Test
    void lastAllowedAttemptWrongBecomesLockedNotInvalidCredentials() {
        store.next = new AttemptResult.Acquired(5); // lần thứ 5 = lần cuối
        assertThat(loginExpectingError(PHONE, "Wrong1234")).isEqualTo(IamErrorCode.ACCOUNT_LOCKED);
    }

    @Test
    void lastAllowedAttemptWithRightPasswordStillLogsIn() {
        store.next = new AttemptResult.Acquired(5); // hệ quả chấp nhận (DD §3.2)
        assertThat(service.login(new LoginCommand(PHONE, PASSWORD)).accessToken())
                .isEqualTo("access");
    }

    @Test
    void storeDownBeforeTheAttemptMeansNoLookupNoBcryptNoToken() {
        store.acquireFails = new SessionStoreUnavailableException("down", null);
        assertThatThrownBy(() -> service.login(new LoginCommand(PHONE, PASSWORD)))
                .isInstanceOf(SessionStoreUnavailableException.class);
        assertThat(users.lookups.get()).isZero();
        assertThat(encoder.matches.get()).isZero();
        assertThat(issued.get()).isZero();
    }

    @Test
    void failingToCreateTheSessionMeansNoAccessTokenIsIssued() {
        store.createFails = new SessionStoreUnavailableException("down", null);
        assertThatThrownBy(() -> service.login(new LoginCommand(PHONE, PASSWORD)))
                .isInstanceOf(SessionStoreUnavailableException.class);
        assertThat(issued.get()).isZero();
    }
}
