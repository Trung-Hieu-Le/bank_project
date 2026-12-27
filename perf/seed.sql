-- Dữ liệu đo tải (ADR-0015). CHỈ chạy trên DB cục bộ dành cho perf, KHÔNG chạy trên DB dùng chung.
-- Tạo :n người dùng CUSTOMER giả (SĐT +84900xxxxx), mỗi người một tài khoản VND, số dư mở ghi như
-- lệnh COMPLETED thật từ EQUITY (cùng cách OpeningBalanceSeeder) nên sổ cái cân bằng.
-- Biến psql: n (số người dùng), pw (mật khẩu chung, lấy từ PERF_PASSWORD), bal (số dư mở).
\getenv pw PERF_PASSWORD
\set ON_ERROR_STOP on
CREATE EXTENSION IF NOT EXISTS pgcrypto;
BEGIN;
DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM app_user WHERE phone LIKE '+84900%') THEN
    RAISE EXCEPTION 'perf users already exist; use a fresh database';
  END IF;
END $$;

CREATE TEMP TABLE perf_seed AS
SELECT i,
       gen_random_uuid() AS user_id, gen_random_uuid() AS account_id, gen_random_uuid() AS transfer_id,
       '+84900' || lpad(i::text, 6, '0') AS phone,
       '9' || lpad(i::text, 11, '0')     AS account_number
FROM generate_series(1, :n) AS i;

INSERT INTO app_user (id, phone, password_hash, role)
SELECT user_id, phone, crypt(:'pw', gen_salt('bf', 10)), 'CUSTOMER' FROM perf_seed;

INSERT INTO account (id, owner_user_id, account_number, balance)
SELECT account_id, user_id, account_number, 0 FROM perf_seed;

INSERT INTO transfer (id, initiator_user_id, source_account_id, destination_account_id,
                      destination_number, amount, note, status, completed_at)
SELECT transfer_id, NULL, '00000000-0000-4000-8000-000000000001', account_id,
       account_number, :bal, 'opening balance', 'COMPLETED', now()
FROM perf_seed;

INSERT INTO ledger_entry (id, transfer_id, account_id, direction, amount, currency)
SELECT gen_random_uuid(), transfer_id, '00000000-0000-4000-8000-000000000001', 'D', :bal, 'VND' FROM perf_seed
UNION ALL
SELECT gen_random_uuid(), transfer_id, account_id, 'C', :bal, 'VND' FROM perf_seed;

UPDATE account SET balance = :bal WHERE id IN (SELECT account_id FROM perf_seed);
UPDATE account SET balance = balance - (:bal::numeric * :n)
 WHERE id = '00000000-0000-4000-8000-000000000001';

-- CSV cho JMeter: phone, srcAccountId, dstAccountNumber (người kế tiếp, vòng tròn)
CREATE TEMP TABLE perf_csv AS
SELECT s.phone, s.account_id, d.account_number
FROM perf_seed s JOIN perf_seed d ON d.i = (s.i % :n) + 1 ORDER BY s.i;
\copy perf_csv TO 'data/users.csv' CSV
COMMIT;
