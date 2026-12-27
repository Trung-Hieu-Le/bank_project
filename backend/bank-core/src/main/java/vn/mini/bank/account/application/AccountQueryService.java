package vn.mini.bank.account.application;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mini.bank.account.AccountQueries;
import vn.mini.bank.account.domain.AccountRepository;
import vn.mini.bank.account.domain.AccountRow;
import vn.mini.bank.common.money.Money;

@Service
@Transactional(readOnly = true)
class AccountQueryService implements AccountQueries {

    private final AccountRepository accounts;

    AccountQueryService(AccountRepository accounts) {
        this.accounts = accounts;
    }

    private static AccountSummary summary(AccountRow r) {
        return new AccountSummary(
                r.id(), r.ownerId(), r.accountNumber(), r.system(), r.active(), r.currency());
    }

    @Override
    public Optional<AccountSummary> findByNumber(String accountNumber) {
        return accounts.findByNumber(accountNumber).map(AccountQueryService::summary);
    }

    @Override
    public Optional<AccountSummary> findById(UUID accountId) {
        if (accountId == null) {
            return Optional.empty();
        }
        return accounts.findById(accountId).map(AccountQueryService::summary);
    }

    @Override
    public Optional<AccountSummary> findOwned(UUID accountId, UUID ownerId) {
        if (accountId == null || ownerId == null) {
            return Optional.empty();
        }
        return accounts.findOwned(accountId, ownerId).map(AccountQueryService::summary);
    }

    @Override
    public boolean exists(UUID accountId) {
        return accountId != null && accounts.exists(accountId);
    }

    @Override
    public List<OwnedAccount> listOwned(UUID ownerId) {
        if (ownerId == null) {
            return List.of();
        }
        return accounts.listOwned(ownerId).stream()
                .map(r ->
                        new OwnedAccount(
                                r.id(),
                                r.accountNumber(),
                                r.currency(),
                                r.status(),
                                Money.of(r.balance().toPlainString(), r.currency())))
                .toList();
    }

    @Override
    public List<AccountBalance> balances(UUID afterId, int limit) {
        if (limit < 1 || limit > 1000) {
            throw new IllegalArgumentException("limit must be 1..1000");
        }
        return accounts.pageAfter(afterId, limit).stream()
                .map(r ->
                        new AccountBalance(
                                r.id(),
                                r.system(),
                                Money.of(r.balance().toPlainString(), r.currency())))
                .toList();
    }
}
