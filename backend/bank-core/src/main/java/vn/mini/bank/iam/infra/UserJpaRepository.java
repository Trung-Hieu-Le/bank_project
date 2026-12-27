package vn.mini.bank.iam.infra;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

interface UserJpaRepository extends JpaRepository<UserEntity, UUID> {

    Optional<UserEntity> findByPhone(String phone);

    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            "update UserEntity u set u.passwordHash = :hash, u.updatedAt = :at"
                    + " where u.id = :id and u.passwordHash = :expected")
    int updatePasswordHash(
            @Param("id") UUID id,
            @Param("expected") String expected,
            @Param("hash") String hash,
            @Param("at") Instant at);
}
