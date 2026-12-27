package vn.mini.bank.account.application;

import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mini.bank.account.AccountBalances;
import vn.mini.bank.account.InsufficientBalanceException;
import vn.mini.bank.account.domain.AccountRepository;
import vn.mini.bank.common.money.Money;

/** Ghi số dư trong transaction của người gọi; không tự mở transaction (MANDATORY). */
@Service
@Transactional(propagation = Propagation.MANDATORY)
class AccountBalanceService implements AccountBalances {

    private final AccountRepository accounts;

    AccountBalanceService(AccountRepository accounts) {
        this.accounts = accounts;
    }

    @Override
    public List<LockedAccount> lockForUpdate(UUID a, UUID b) {
        return accounts.lockForUpdate(a, b).stream()
                .map(r ->
                        new LockedAccount(
                                r.id(),
                                r.ownerId(),
                                r.system(),
                                r.active(),
                                r.currency(),
                                Money.of(r.balance().toPlainString(), r.currency())))
                .toList();
    }

    @Override
    public void debit(UUID accountId, Money amount) {
        if (accounts.debit(accountId, amount.requirePositive().amount()) != 1) {
            throw new InsufficientBalanceException();
        }
    }

    @Override
    public void credit(UUID accountId, Money amount) {
        if (accounts.credit(accountId, amount.requirePositive().amount()) != 1) {
            throw new IllegalStateException("account not found for credit");
        }
    }
}
