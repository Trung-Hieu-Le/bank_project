package vn.mini.bank.ledger.domain;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public interface LedgerRepository {

    /**
     * @param direction {@code 'D'} hoặc {@code 'C'} (khớp cột {@code direction}).
     */
    void insert(
            UUID id,
            UUID transferId,
            UUID accountId,
            char direction,
            BigDecimal amount,
            String currency);

    /**
     * @param kind {@code ORIGINAL} hoặc {@code REVERSAL} (khớp cột {@code posting_kind}).
     */
    void insertInterbank(
            UUID id,
            UUID interbankTransferId,
            String kind,
            UUID accountId,
            char direction,
            BigDecimal amount,
            String currency);

    /** Một dòng lịch sử đã nối với đối ứng; {@code direction} là {@code 'D'} hoặc {@code 'C'}. */
    record HistoryRow(
            UUID transferId,
            char direction,
            String counterpartyNumber,
            BigDecimal amount,
            String currency,
            java.time.Instant completedAt,
            String source,
            String status,
            String bankCode,
            String postingKind) {}

    List<HistoryRow> history(UUID accountId, int offset, int limit);

    /** Tài khoản có số dư khác tổng bút toán (C trừ D). */
    record Mismatch(UUID accountId, BigDecimal balance, BigDecimal ledgerSum) {}

    /** Chạy trong transaction {@code REPEATABLE READ} chỉ đọc để có ảnh chụp nhất quán. */
    List<Mismatch> findBalanceMismatches();
}
