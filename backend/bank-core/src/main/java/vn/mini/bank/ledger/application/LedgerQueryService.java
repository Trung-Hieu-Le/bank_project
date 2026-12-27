package vn.mini.bank.ledger.application;

import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.ledger.LedgerPosting.Direction;
import vn.mini.bank.ledger.LedgerPosting.PostingKind;
import vn.mini.bank.ledger.LedgerQueries;
import vn.mini.bank.ledger.LedgerQueries.Source;
import vn.mini.bank.ledger.domain.LedgerRepository;

@Service
@Transactional(readOnly = true)
class LedgerQueryService implements LedgerQueries {

    private final LedgerRepository ledger;

    LedgerQueryService(LedgerRepository ledger) {
        this.ledger = ledger;
    }

    @Override
    public List<HistoryEntry> history(UUID accountId, int offset, int limit) {
        return ledger.history(accountId, offset, limit).stream()
                .map(r ->
                        new HistoryEntry(
                                r.transferId(),
                                r.direction() == 'D' ? Direction.DEBIT : Direction.CREDIT,
                                r.counterpartyNumber(),
                                Money.of(r.amount().toPlainString(), r.currency()),
                                r.completedAt(),
                                Source.valueOf(r.source()),
                                r.status(),
                                r.bankCode(),
                                PostingKind.valueOf(r.postingKind())))
                .toList();
    }
}
