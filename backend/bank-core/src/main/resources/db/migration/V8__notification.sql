-- DD notification §5.1: thông báo biến động số dư trong app. Chỉ lưu số tài khoản đã che;
-- balance_after là số dư của CHÍNH chủ dòng, note là nội dung chuyển tiền (dữ liệu nhạy cảm, không log).
CREATE TABLE notification (
  id                  UUID          PRIMARY KEY,
  user_id             UUID          NOT NULL REFERENCES app_user(id),
  -- KHÔNG có FK tới account: kiểm FK khóa FOR KEY SHARE dòng account, đụng FOR UPDATE của đường
  -- tiền và gây deadlock (NFR-02). Tài khoản không bao giờ bị xóa; recorder đã kiểm tồn tại.
  account_id          UUID          NOT NULL,
  transfer_id         UUID          NOT NULL REFERENCES transfer(id),
  direction           VARCHAR(6)    NOT NULL,
  amount              NUMERIC(19,4) NOT NULL,
  currency            CHAR(3)       NOT NULL,
  balance_after       NUMERIC(19,4),
  note                VARCHAR(140),
  account_masked      VARCHAR(34)   NOT NULL,
  counterparty_masked VARCHAR(34)   NOT NULL,
  occurred_at         TIMESTAMPTZ   NOT NULL,
  created_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),
  read_at             TIMESTAMPTZ,
  CONSTRAINT uq_notification_transfer_account UNIQUE (transfer_id, account_id),
  CONSTRAINT ck_notification_direction CHECK (direction IN ('DEBIT','CREDIT')),
  CONSTRAINT ck_notification_amount CHECK (amount > 0)
);
CREATE INDEX ix_notification_user_time ON notification (user_id, occurred_at DESC, id DESC);
CREATE INDEX ix_notification_unread ON notification (user_id) WHERE read_at IS NULL;
