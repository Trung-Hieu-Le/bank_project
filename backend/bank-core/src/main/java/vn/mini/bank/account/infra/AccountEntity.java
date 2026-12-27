package vn.mini.bank.account.infra;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import vn.mini.bank.account.domain.AccountRow;

/**
 * Ánh xạ CHỈ ĐỌC bảng {@code account} (ADR-0013). {@code @Immutable}: Hibernate không bao giờ
 * UPDATE; số dư chỉ đổi qua SQL có khóa ở {@link PersistentAccountRepository}. Không dùng entity
 * này để đọc số dư trong cùng transaction sau khi đã debit/credit (cache cấp 1 có thể cũ).
 */
@Entity
@Immutable
@Table(name = "account")
class AccountEntity {

    @Id private UUID id;

    @Column(name = "owner_user_id")
    private UUID ownerUserId;

    @Column(name = "is_system")
    private boolean system;

    @Column(name = "account_number")
    private String accountNumber;

    private String currency;
    private String status;
    private BigDecimal balance;

    protected AccountEntity() {}

    AccountRow toRow() {
        return new AccountRow(
                id, ownerUserId, system, accountNumber, currency.trim(), status, balance);
    }
}
