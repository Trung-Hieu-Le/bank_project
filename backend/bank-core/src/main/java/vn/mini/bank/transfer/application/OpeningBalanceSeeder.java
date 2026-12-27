package vn.mini.bank.transfer.application;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mini.bank.account.AccountBalances;
import vn.mini.bank.account.AccountQueries;
import vn.mini.bank.audit.AuditWriter;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.ledger.LedgerPosting;
import vn.mini.bank.ledger.LedgerPosting.Direction;
import vn.mini.bank.ledger.LedgerPosting.Entry;
import vn.mini.bank.transfer.OpeningBalances;
import vn.mini.bank.transfer.domain.SystemAccounts;
import vn.mini.bank.transfer.domain.Transfer;
import vn.mini.bank.transfer.domain.TransferRepository;
import vn.mini.bank.transfer.domain.TransferStatus;

/**
 * Số dư mở (D10): một lệnh {@code COMPLETED} thật từ tài khoản {@code EQUITY} qua {@code
 * LedgerPosting}, nên sổ cái cân bằng và job đối chiếu không báo lệch. Idempotent theo tài khoản
 * đích.
 *
 * <p>Bean này tạo tiền từ hư không nên CHỈ tồn tại khi {@code transfer.seeder.enabled=true} (mặc
 * định tắt; bật ở test và profile dev/demo). Production không có bean này.
 */
@Service
@ConditionalOnProperty(name = "transfer.seeder.enabled", havingValue = "true")
public class OpeningBalanceSeeder implements OpeningBalances {

    private final AccountQueries accounts;
    private final AccountBalances balances;
    private final LedgerPosting ledger;
    private final TransferRepository transfers;
    private final AuditWriter audit;
    private final Clock clock;

    OpeningBalanceSeeder(
            AccountQueries accounts,
            AccountBalances balances,
            LedgerPosting ledger,
            TransferRepository transfers,
            AuditWriter audit,
            Clock clock) {
        this.accounts = accounts;
        this.balances = balances;
        this.ledger = ledger;
        this.transfers = transfers;
        this.audit = audit;
        this.clock = clock;
    }

    @Override
    public java.util.Optional<UUID> firstSeededAccount() {
        return transfers.firstSystemTransferDestination();
    }

    @Override
    @Transactional
    public boolean seed(String accountNumber, Money amount) {
        var target =
                accounts.findByNumber(accountNumber)
                        .filter(a -> !a.system())
                        .orElseThrow(() -> new IllegalArgumentException("account not found"));
        // Khóa EQUITY + đích một câu ORDER BY id (cùng thứ tự khóa với luồng khách)
        balances.lockForUpdate(SystemAccounts.EQUITY_ID, target.id());
        if (transfers.existsSystemTransferTo(target.id())) {
            return false;
        }
        var now = clock.instant();
        UUID id = UUID.randomUUID();
        transfers.insert(
                new Transfer(
                        id,
                        null,
                        SystemAccounts.EQUITY_ID,
                        target.id(),
                        accountNumber,
                        amount.requirePositive(),
                        "opening balance",
                        TransferStatus.COMPLETED,
                        null,
                        null,
                        now,
                        now));
        ledger.post(
                id,
                List.of(
                        new Entry(SystemAccounts.EQUITY_ID, Direction.DEBIT, amount),
                        new Entry(target.id(), Direction.CREDIT, amount)));
        balances.debit(SystemAccounts.EQUITY_ID, amount);
        balances.credit(target.id(), amount);
        audit.record(
                new AuditWriter.Event("TRANSFER_COMPLETED", "SUCCESS", null, id, null, "seed"));
        return true;
    }
}
