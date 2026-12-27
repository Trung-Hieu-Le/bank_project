-- Bất biến tiền sau khi đo (chỉ đọc). Chạy khi không còn lệnh đang gửi.
--   docker compose ... exec -T postgres psql -U <user> -d <db> < perf/interbank_check.sql
\echo '== Lệnh liên ngân hàng theo chiều và trạng thái =='
SELECT direction, status, count(*), sum(amount)::bigint AS amount FROM interbank_transfer GROUP BY 1, 2 ORDER BY 1, 2;

\echo '== Sổ cái: tổng Nợ - tổng Có (phải là 0) =='
SELECT sum(CASE direction WHEN 'D' THEN amount ELSE -amount END)::bigint AS debit_minus_credit FROM ledger_entry;

\echo '== Lệnh đi: có cả hoàn tiền lẫn tất toán, hoặc số bút toán sai (phải là 0 dòng) =='
-- Gốc = 2 dòng; bút toán đảo (hoàn tiền) = thêm 2 dòng, chỉ lệnh FAILED được có.
SELECT t.id, t.status,
       count(e.*) FILTER (WHERE e.posting_kind = 'ORIGINAL') AS original,
       count(e.*) FILTER (WHERE e.posting_kind = 'REVERSAL') AS reversal
FROM interbank_transfer t LEFT JOIN ledger_entry e ON e.interbank_transfer_id = t.id
WHERE t.direction = 'OUTBOUND'
GROUP BY t.id, t.status
HAVING (t.status IN ('PENDING', 'COMPLETED')
        AND (count(e.*) FILTER (WHERE e.posting_kind = 'ORIGINAL') <> 2
             OR count(e.*) FILTER (WHERE e.posting_kind = 'REVERSAL') <> 0))
    OR (t.status = 'FAILED'
        AND count(e.*) FILTER (WHERE e.posting_kind = 'ORIGINAL') <> count(e.*) FILTER (WHERE e.posting_kind = 'REVERSAL'));

\echo '== Tài khoản trung gian: số dư so với (lệnh đi đã trừ chưa hoàn - lệnh đến thành công), diff phải là 0 =='
WITH expected AS (
  SELECT coalesce((SELECT sum(t.amount) FROM interbank_transfer t WHERE t.direction = 'OUTBOUND'
                     AND EXISTS (SELECT 1 FROM ledger_entry e WHERE e.interbank_transfer_id = t.id AND e.posting_kind = 'ORIGINAL')
                     AND NOT EXISTS (SELECT 1 FROM ledger_entry e WHERE e.interbank_transfer_id = t.id AND e.posting_kind = 'REVERSAL')), 0)
       - coalesce((SELECT sum(amount) FROM interbank_transfer WHERE direction = 'INBOUND' AND status = 'COMPLETED'), 0) AS value)
SELECT a.balance::bigint AS clearing_balance, x.value::bigint AS expected, (a.balance - x.value)::bigint AS diff
FROM account a, expected x WHERE a.id = '00000000-0000-4000-8000-000000000002';

\echo '== Số dư tài khoản khách so với sổ cái (phải là 0 dòng) =='
SELECT a.id, a.balance::bigint,
       coalesce(sum(CASE e.direction WHEN 'C' THEN e.amount ELSE -e.amount END), 0)::bigint AS from_ledger
FROM account a LEFT JOIN ledger_entry e ON e.account_id = a.id
WHERE NOT a.is_system
GROUP BY a.id, a.balance
HAVING a.balance <> coalesce(sum(CASE e.direction WHEN 'C' THEN e.amount ELSE -e.amount END), 0);
