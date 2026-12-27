-- internal-transfer D10: tài khoản hệ thống EQUITY làm đối ứng cho số dư mở (không chủ, được âm).
-- Số dư mở của tài khoản test được ghi bằng một lệnh COMPLETED thật (OpeningBalanceSeeder), không UPDATE tay.
INSERT INTO account (id, owner_user_id, is_system, account_number, currency, status, balance)
VALUES ('00000000-0000-4000-8000-000000000001', NULL, true, '000000000000', 'VND', 'ACTIVE', 0);
