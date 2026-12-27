package vn.mini.bank.iam.application;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionOperations;
import vn.mini.bank.common.logging.Masking;
import vn.mini.bank.iam.domain.IamErrorCode;
import vn.mini.bank.iam.domain.IamException;
import vn.mini.bank.iam.domain.PasswordPolicy;
import vn.mini.bank.iam.domain.PhoneNumber;
import vn.mini.bank.iam.domain.Role;
import vn.mini.bank.iam.domain.UserAccount;
import vn.mini.bank.iam.domain.UserRepository;
import vn.mini.bank.iam.domain.UserStatus;

/**
 * Seed tài khoản ADMIN từ cấu hình (UC-08, DD §6.4). Chạy sau khi mọi bean (kể cả migration Flyway)
 * đã khởi tạo, trước khi mở cổng web. Cấu hình sai là lỗi khởi động (fail-closed); không có mật
 * khẩu mặc định; không bao giờ nâng quyền một tài khoản CUSTOMER sẵn có. Thông báo lỗi chỉ nêu SĐT
 * đã che, không in mật khẩu.
 */
public final class SeedAdminInitializer implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(SeedAdminInitializer.class);

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final Clock clock;
    private final String phone;
    private final String password;
    private final TransactionOperations tx;
    private final SecurityEventPublisher events;

    public SeedAdminInitializer(
            UserRepository users,
            PasswordEncoder encoder,
            Clock clock,
            String phone,
            String password,
            TransactionOperations tx,
            SecurityEventPublisher events) {
        this.users = users;
        this.encoder = encoder;
        this.clock = clock;
        this.phone = phone;
        this.password = password;
        this.tx = tx;
        this.events = events;
    }

    @Override
    public void afterSingletonsInstantiated() {
        boolean hasPhone = phone != null && !phone.isBlank();
        boolean hasPassword = password != null && !password.isBlank();
        if (!hasPhone && !hasPassword) {
            log.info("no admin seeded");
            return;
        }
        if (hasPhone != hasPassword) {
            throw new IllegalStateException(
                    "ADMIN_SEED_PHONE and ADMIN_SEED_PASSWORD must be set together or both empty");
        }
        String e164 =
                PhoneNumber.normalize(phone)
                        .orElseThrow(
                                () -> new IllegalStateException("ADMIN_SEED_PHONE is not valid"));
        var violations = PasswordPolicy.violations(password);
        if (!violations.isEmpty()) {
            throw new IllegalStateException(
                    "ADMIN_SEED_PASSWORD violates the password policy: " + violations);
        }
        String masked = Masking.phone(e164);

        var existing = users.findByPhone(e164);
        if (existing.isEmpty()) {
            var admin =
                    new UserAccount(
                            UUID.randomUUID(),
                            e164,
                            encoder.encode(password),
                            Role.ADMIN,
                            UserStatus.ACTIVE,
                            null,
                            clock.instant().truncatedTo(ChronoUnit.MICROS));
            try {
                tx.executeWithoutResult(status -> {
                    users.insert(admin);
                    events.record(
                            SecurityEvent.of(SecurityEvent.Type.ADMIN_SEEDED, admin.id(), e164));
                });
                log.info("admin seeded: phone={}", masked);
                return;
            } catch (IamException e) {
                if (e.code() != IamErrorCode.PHONE_ALREADY_REGISTERED) {
                    throw e;
                }
                // Instance khác vừa tạo: đọc lại và coi như đã có.
                existing = users.findByPhone(e164);
            }
        }
        UserAccount found =
                existing.orElseThrow(() ->
                        new IllegalStateException("admin seed raced and vanished: " + masked));
        if (found.role() != Role.ADMIN) {
            throw new IllegalStateException(
                    "ADMIN_SEED_PHONE "
                            + masked
                            + " belongs to an existing non-ADMIN account; refusing to promote it");
        }
        log.info("admin already present: phone={}", masked);
    }
}
