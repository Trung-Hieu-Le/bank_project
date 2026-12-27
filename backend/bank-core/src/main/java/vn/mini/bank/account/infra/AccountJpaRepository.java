package vn.mini.bank.account.infra;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;

interface AccountJpaRepository extends JpaRepository<AccountEntity, UUID> {

    Optional<AccountEntity> findByAccountNumber(String accountNumber);

    Optional<AccountEntity> findByIdAndOwnerUserId(UUID id, UUID ownerUserId);

    List<AccountEntity> findAllByOrderByIdAsc(Limit limit);

    List<AccountEntity> findByIdGreaterThanOrderByIdAsc(UUID after, Limit limit);
}
