package vn.mini.bank.ledger.application;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.ledger.LedgerPosting;
import vn.mini.bank.ledger.domain.LedgerRepository;

/** Kiểm tra cân bằng ở tầng ứng dụng (lỗi sớm, rõ); DB kiểm lại bằng constraint trigger. */
@Service
@Transactional(propagation = Propagation.MANDATORY)
class LedgerPostingService implements LedgerPosting {

    private final LedgerRepository ledger;

    LedgerPostingService(LedgerRepository ledger) {
        this.ledger = ledger;
    }

    @Override
    public void post(UUID transferId, List<Entry> entries) {
        String currency = requireBalanced(transferId, entries);
        for (Entry e : entries) {
            ledger.insert(
                    UUID.randomUUID(),
                    transferId,
                    e.accountId(),
                    code(e),
                    e.amount().amount(),
                    currency);
        }
    }

    @Override
    public void postInterbank(UUID interbankTransferId, PostingKind kind, List<Entry> entries) {
        if (kind == null) {
            throw new IllegalArgumentException("a posting needs a kind");
        }
        String currency = requireBalanced(interbankTransferId, entries);
        for (Entry e : entries) {
            ledger.insertInterbank(
                    UUID.randomUUID(),
                    interbankTransferId,
                    kind.name(),
                    e.accountId(),
                    code(e),
                    e.amount().amount(),
                    currency);
        }
    }

    private static char code(Entry e) {
        return e.direction() == Direction.DEBIT ? 'D' : 'C';
    }

    /** Kiểm tra chung trước khi ghi; trả mã tiền tệ. */
    private static String requireBalanced(UUID transferId, List<Entry> entries) {
        if (transferId == null || entries == null || entries.size() < 2) {
            throw new IllegalArgumentException("a posting needs a transfer and at least 2 entries");
        }
        String currency = entries.get(0).amount().currency().getCurrencyCode();
        BigDecimal debit = BigDecimal.ZERO;
        BigDecimal credit = BigDecimal.ZERO;
        for (Entry e : entries) {
            Money m = e.amount().requirePositive();
            if (!m.currency().getCurrencyCode().equals(currency)) {
                throw new IllegalArgumentException("mixed currencies in one posting");
            }
            if (e.direction() == Direction.DEBIT) {
                debit = debit.add(m.amount());
            } else {
                credit = credit.add(m.amount());
            }
        }
        if (debit.compareTo(credit) != 0) {
            throw new IllegalArgumentException("unbalanced posting");
        }
        return currency;
    }
}
