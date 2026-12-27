package vn.mini.bank.iam.application;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mini.bank.iam.application.SecurityEvent.Type;
import vn.mini.bank.iam.domain.AccountLockedException;
import vn.mini.bank.iam.domain.AttemptResult;
import vn.mini.bank.iam.domain.DisplayName;
import vn.mini.bank.iam.domain.IamErrorCode;
import vn.mini.bank.iam.domain.IamException;
import vn.mini.bank.iam.domain.PhoneNumber;
import vn.mini.bank.iam.domain.RefreshTokens;
import vn.mini.bank.iam.domain.Role;
import vn.mini.bank.iam.domain.RotateResult;
import vn.mini.bank.iam.domain.SessionStore;
import vn.mini.bank.iam.domain.Sha256;
import vn.mini.bank.iam.domain.UserAccount;
import vn.mini.bank.iam.domain.UserRepository;
import vn.mini.bank.iam.domain.UserStatus;

/** Các use case xác thực. P7: {@code register}. P8: {@code login}. */
@Service
public class AuthService {

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final SessionStore sessions;
    private final TokenIssuer tokens;
    private final AuthSettings settings;
    private final SecurityEventPublisher events;

    /**
     * Băm giả cùng cost để đường "không có user" tốn thời gian như đường "sai mật khẩu" (NFR-02).
     */
    private final String dummyHash;

    public AuthService(
            UserRepository users,
            PasswordEncoder encoder,
            TransactionTemplate tx,
            Clock clock,
            SessionStore sessions,
            TokenIssuer tokens,
            AuthSettings settings,
            SecurityEventPublisher events) {
        this.users = users;
        this.encoder = encoder;
        this.tx = tx;
        this.clock = clock;
        this.sessions = sessions;
        this.tokens = tokens;
        this.settings = settings;
        this.events = events;
        this.dummyHash = encoder.encode(UUID.randomUUID().toString());
    }

    /**
     * Đăng ký CUSTOMER (UC-01). Vai trò luôn là CUSTOMER, không nhận từ đầu vào (FR-12). Băm bcrypt
     * (chậm có chủ đích) chạy <b>trước</b> khi mở transaction để không giữ kết nối DB trong lúc
     * băm.
     */
    public UserAccount register(RegisterCommand cmd) {
        // Đầu vào đã validate ở biên; chuẩn hóa lại ở đây để domain không tin DTO.
        String phone =
                PhoneNumber.normalize(cmd.phone())
                        .orElseThrow(() -> new IllegalArgumentException("phone not normalized"));
        String hash = encoder.encode(cmd.password());
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS); // đúng độ chính xác của DB
        UserAccount user =
                new UserAccount(
                        UUID.randomUUID(),
                        phone,
                        hash,
                        Role.CUSTOMER,
                        UserStatus.ACTIVE,
                        DisplayName.normalize(cmd.displayName()),
                        now);
        tx.executeWithoutResult(status -> {
            users.insert(user);
            events.record(SecurityEvent.of(Type.REGISTER, user.id(), phone));
        });
        return user;
    }

    /**
     * Đăng nhập (UC-02, DD §3.2 R4). Thứ tự quan trọng:
     *
     * <ol>
     *   <li>đặt chỗ một lần thử <b>trước</b> bcrypt (nguyên tử): đang khóa thì từ chối ngay, không
     *       chạy bcrypt, nên request song song không vượt được giới hạn;
     *   <li>luôn chạy đúng một lần bcrypt (hash giả nếu không có user hoặc user DISABLED) để thời
     *       gian và lỗi không phân biệt SĐT lạ với sai mật khẩu;
     *   <li>sai ở lần thứ {@code loginMaxFails} → khóa; đúng → xóa bộ đếm rồi cấp token.
     * </ol>
     *
     * Mọi lỗi của {@link SessionStore} thoát ra dưới dạng ngoại lệ (fail-closed), không cấp token.
     */
    public LoginResult login(LoginCommand cmd) {
        String phone =
                PhoneNumber.normalize(cmd.phone())
                        .orElseThrow(() -> new IllegalArgumentException("phone not normalized"));
        String phoneKey = Sha256.hex(phone);

        AttemptResult attempt =
                sessions.acquireAttempt(
                        phoneKey,
                        settings.loginMaxFails(),
                        settings.loginLock(),
                        settings.loginLock());
        if (attempt instanceof AttemptResult.Locked locked) {
            events.loginRejectedWhileLocked();
            throw new AccountLockedException(locked.remaining());
        }
        int count = ((AttemptResult.Acquired) attempt).count();

        UserAccount user = users.findByPhone(phone).orElse(null);
        boolean usable = user != null && user.status() == UserStatus.ACTIVE;
        boolean matches = encoder.matches(cmd.password(), usable ? user.passwordHash() : dummyHash);

        if (!usable || !matches) {
            UUID userId = user == null ? null : user.id();
            events.publish(SecurityEvent.of(Type.LOGIN_FAILED, userId, phone));
            if (count >= settings.loginMaxFails()) {
                events.publish(SecurityEvent.of(Type.ACCOUNT_LOCKED, userId, phone));
                throw new AccountLockedException(settings.loginLock());
            }
            throw new IamException(IamErrorCode.INVALID_CREDENTIALS);
        }

        sessions.clearFailures(phoneKey);
        String refreshToken = RefreshTokens.generate();
        sessions.createSession(Sha256.hex(refreshToken), user.id(), settings.refreshTtl());
        // IAM-M3 (FR-08): đổi mật khẩu có thể commit và revokeAll xong trong lúc bcrypt chạy. Đọc
        // lại SAU khi tạo phiên: thấy bản cũ thì revokeAll của lần đổi chưa chạy và sẽ quét phiên
        // này; thấy bản mới thì tự thu hồi ở đây.
        UserAccount current = users.findById(user.id()).orElse(null);
        if (current == null
                || current.status() != UserStatus.ACTIVE
                || !current.passwordHash().equals(user.passwordHash())) {
            sessions.revoke(Sha256.hex(refreshToken));
            events.publish(SecurityEvent.of(Type.LOGIN_FAILED, user.id(), phone));
            throw new IamException(IamErrorCode.INVALID_CREDENTIALS);
        }
        String access = tokens.issue(current.id(), current.role());
        events.publish(SecurityEvent.of(Type.LOGIN_SUCCESS, current.id(), phone));
        return new LoginResult(
                access,
                settings.accessTtl().toSeconds(),
                refreshToken,
                settings.refreshTtl().toSeconds());
    }

    /**
     * Xoay refresh token (UC-03, DD §6.3). Sai định dạng → từ chối mà không tra kho phiên. Token
     * không có / hết hạn / đã xoay đều ra cùng một lỗi (không lộ). Dùng lại token đã xoay đã làm
     * kho thu hồi mọi phiên (sự kiện {@code REFRESH_REUSE_DETECTED}). Người dùng không còn hoặc
     * DISABLED → thu hồi mọi phiên rồi từ chối. Role đọc lại từ DB.
     */
    public LoginResult refresh(String refreshToken) {
        if (!RefreshTokens.isWellFormed(refreshToken)) {
            throw new IamException(IamErrorCode.INVALID_REFRESH_TOKEN);
        }
        String next = RefreshTokens.generate();
        RotateResult r =
                sessions.rotate(Sha256.hex(refreshToken), Sha256.hex(next), settings.refreshTtl());
        if (r instanceof RotateResult.Reused reused) {
            events.publish(SecurityEvent.of(Type.REFRESH_REUSE_DETECTED, reused.userId()));
            throw new IamException(IamErrorCode.INVALID_REFRESH_TOKEN);
        }
        if (!(r instanceof RotateResult.Ok ok)) {
            throw new IamException(IamErrorCode.INVALID_REFRESH_TOKEN);
        }
        UserAccount user = users.findById(ok.userId()).orElse(null);
        if (user == null || user.status() != UserStatus.ACTIVE) {
            sessions.revokeAll(ok.userId());
            events.sessionsRevoked(ok.userId());
            throw new IamException(IamErrorCode.INVALID_REFRESH_TOKEN);
        }
        return new LoginResult(
                tokens.issue(user.id(), user.role()),
                settings.accessTtl().toSeconds(),
                next,
                settings.refreshTtl().toSeconds());
    }

    /**
     * Đăng xuất (UC-04, DD R8): luôn thành công trừ khi kho phiên lỗi (ngoại lệ thoát ra → 503).
     * Token sai định dạng hoặc không có thì không làm gì (không lộ).
     */
    public void logout(String refreshToken, boolean allSessions) {
        if (!RefreshTokens.isWellFormed(refreshToken)) {
            return;
        }
        RotateResult r = sessions.revoke(Sha256.hex(refreshToken));
        if (r instanceof RotateResult.Ok ok && allSessions) {
            sessions.revokeAll(ok.userId());
            events.sessionsRevoked(ok.userId());
        } else if (r instanceof RotateResult.Reused reused) {
            events.publish(SecurityEvent.of(Type.REFRESH_REUSE_DETECTED, reused.userId()));
        }
    }

    /**
     * Đổi mật khẩu (UC-05, DD R6). Mật khẩu mới đã được validate ở biên (trước khi đụng bộ đếm).
     * Dùng cùng bộ đếm với login (khóa theo SĐT) nên không thể dùng endpoint này để dò mật khẩu cũ
     * mà né giới hạn. Thứ tự: đặt chỗ lần thử → bcrypt mật khẩu cũ → (đúng) xóa bộ đếm, ghi hash
     * mới trong transaction → <b>sau commit</b> mới thu hồi mọi phiên. {@code revokeAll} lỗi thì
     * mật khẩu mới vẫn hiệu lực (đã commit) và lỗi thoát ra thành 503.
     */
    public void changePassword(UUID userId, String oldPassword, String newPassword) {
        UserAccount user = users.findById(userId).orElse(null);
        if (user == null || user.status() != UserStatus.ACTIVE) {
            throw new IamException(IamErrorCode.UNAUTHENTICATED);
        }
        String phoneKey = Sha256.hex(user.phone());
        AttemptResult attempt =
                sessions.acquireAttempt(
                        phoneKey,
                        settings.loginMaxFails(),
                        settings.loginLock(),
                        settings.loginLock());
        if (attempt instanceof AttemptResult.Locked locked) {
            throw new AccountLockedException(locked.remaining());
        }
        int count = ((AttemptResult.Acquired) attempt).count();

        if (!encoder.matches(oldPassword, user.passwordHash())) {
            if (count >= settings.loginMaxFails()) {
                events.publish(SecurityEvent.of(Type.ACCOUNT_LOCKED, userId, user.phone()));
                throw new AccountLockedException(settings.loginLock());
            }
            throw new IamException(IamErrorCode.INVALID_OLD_PASSWORD);
        }

        sessions.clearFailures(phoneKey);
        String newHash = encoder.encode(newPassword);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        // Ghi có điều kiện theo hash vừa kiểm: hai lần đổi song song không ghi đè nhau.
        boolean updated =
                tx.execute(status -> {
                    boolean done =
                            users.updatePasswordHash(userId, user.passwordHash(), newHash, now);
                    if (done) {
                        events.record(
                                SecurityEvent.of(Type.PASSWORD_CHANGED, userId, user.phone()));
                    }
                    return done;
                });
        if (!updated) {
            throw new IamException(IamErrorCode.INVALID_OLD_PASSWORD);
        }
        try {
            sessions.revokeAll(userId);
        } catch (RuntimeException e) {
            // Mật khẩu đã đổi nhưng refresh cũ chưa bị thu hồi: ghi lại để xử lý.
            events.publish(SecurityEvent.of(Type.PASSWORD_CHANGE_REVOKE_FAILED, userId));
            throw e;
        }
    }
}
