-- T10: consumer mẫu 'notification' khử trùng theo transfer_id (Kafka giao at-least-once).
-- Không lưu số tài khoản đầy đủ hay OTP.
CREATE TABLE notification_log (
    transfer_id            UUID PRIMARY KEY,
    destination_account_id UUID NOT NULL,
    created_at             TIMESTAMPTZ NOT NULL DEFAULT now()
);
