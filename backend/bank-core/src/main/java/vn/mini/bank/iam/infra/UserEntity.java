package vn.mini.bank.iam.infra;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import vn.mini.bank.iam.domain.Role;
import vn.mini.bank.iam.domain.UserAccount;
import vn.mini.bank.iam.domain.UserStatus;

/** Ánh xạ bảng {@code app_user} (ADR-0013). Không lộ ra ngoài {@code infra}; id gán tay. */
@Entity
@Table(name = "app_user")
class UserEntity {

    @Id private UUID id;

    @Column(nullable = false, updatable = false)
    private String phone;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private Role role;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private UserStatus status;

    @Column(name = "display_name")
    private String displayName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected UserEntity() {}

    static UserEntity from(UserAccount u) {
        UserEntity e = new UserEntity();
        e.id = u.id();
        e.phone = u.phone();
        e.passwordHash = u.passwordHash();
        e.role = u.role();
        e.status = u.status();
        e.displayName = u.displayName();
        e.createdAt = u.createdAt();
        e.updatedAt = u.createdAt();
        return e;
    }

    UserAccount toDomain() {
        return new UserAccount(id, phone, passwordHash, role, status, displayName, createdAt);
    }
}
