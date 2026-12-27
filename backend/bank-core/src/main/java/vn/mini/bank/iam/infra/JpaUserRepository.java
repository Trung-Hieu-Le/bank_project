package vn.mini.bank.iam.infra;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import vn.mini.bank.iam.domain.IamErrorCode;
import vn.mini.bank.iam.domain.IamException;
import vn.mini.bank.iam.domain.UserAccount;
import vn.mini.bank.iam.domain.UserRepository;

/**
 * Cài đặt bằng Spring Data JPA/Hibernate (ADR-0013). Trùng SĐT dựa vào ràng buộc UNIQUE của DB:
 * {@code saveAndFlush} đẩy INSERT ngay để bắt vi phạm tại đây (không kiểm-rồi-ghi).
 */
@Repository
class JpaUserRepository implements UserRepository {

    private final UserJpaRepository jpa;

    JpaUserRepository(UserJpaRepository jpa) {
        this.jpa = jpa;
    }

    @Override
    @Transactional
    public void insert(UserAccount u) {
        try {
            // id gán tay nên Spring Data coi là entity đã tồn tại và dùng merge (1 SELECT rồi
            // INSERT);
            // UUID mới nên luôn là INSERT. Ràng buộc UNIQUE vẫn là hàng rào chống trùng.
            jpa.saveAndFlush(UserEntity.from(u));
        } catch (DataIntegrityViolationException e) {
            throw new IamException(IamErrorCode.PHONE_ALREADY_REGISTERED);
        }
    }

    @Override
    public Optional<UserAccount> findByPhone(String phoneE164) {
        return jpa.findByPhone(phoneE164).map(UserEntity::toDomain);
    }

    @Override
    public Optional<UserAccount> findById(UUID id) {
        return jpa.findById(id).map(UserEntity::toDomain);
    }

    @Override
    public boolean updatePasswordHash(UUID id, String expectedHash, String newHash, Instant at) {
        return jpa.updatePasswordHash(id, expectedHash, newHash, at) == 1;
    }
}
