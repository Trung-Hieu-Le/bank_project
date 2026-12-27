-- interbank-transfer T5 + F2 (DD interbank §5.1, ADR-0019): lệnh liên ngân hàng, tài khoản bù trừ Napas,
-- và mở rộng ledger_entry / notification / audit_log. Chỉ tiến; không sửa V1-V8.

CREATE TABLE interbank_transfer (
  id                 UUID PRIMARY KEY,
  direction          VARCHAR(8)  NOT NULL CHECK (direction IN ('OUTBOUND','INBOUND')),
  status             VARCHAR(16) NOT NULL CHECK (status IN ('PENDING_OTP','PENDING','COMPLETED','FAILED')),
  initiator_user_id  UUID REFERENCES app_user(id),
  account_id         UUID REFERENCES account(id),       -- nguồn (đi) hoặc đích (đến)
  bank_code          VARCHAR(10) NOT NULL,
  external_account   VARCHAR(19) NOT NULL,              -- đến: tài khoản đích được yêu cầu
  external_name      VARCHAR(100),
  amount             NUMERIC(19,4) NOT NULL CHECK (amount > 0 AND amount = trunc(amount)),
  note               VARCHAR(140),
  partner_txn_id     VARCHAR(64),
  idempotency_key    VARCHAR(64),
  request_hash       CHAR(64),
  error_code         VARCHAR(40),
  usage_date         DATE,
  otp_expires_at     TIMESTAMPTZ,
  query_attempts     INTEGER NOT NULL DEFAULT 0,
  next_query_at      TIMESTAMPTZ,
  manual_review      BOOLEAN NOT NULL DEFAULT false,
  created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
  completed_at       TIMESTAMPTZ,
  CHECK ((direction = 'OUTBOUND') = (initiator_user_id IS NOT NULL AND idempotency_key IS NOT NULL
         AND request_hash IS NOT NULL)),
  CHECK (direction = 'OUTBOUND' OR partner_txn_id IS NOT NULL),
  CHECK ((status = 'FAILED') = (error_code IS NOT NULL)),
  CHECK ((status = 'COMPLETED') = (completed_at IS NOT NULL)),
  CHECK (status <> 'PENDING_OTP' OR otp_expires_at IS NOT NULL),
  CHECK (status NOT IN ('PENDING','COMPLETED') OR account_id IS NOT NULL),
  CONSTRAINT ck_ib_inbound_no_initiator CHECK (direction = 'OUTBOUND'
         OR num_nonnulls(initiator_user_id, idempotency_key, request_hash) = 0),
  CONSTRAINT ck_ib_pending_outbound CHECK (direction <> 'OUTBOUND' OR status <> 'PENDING'
         OR (usage_date IS NOT NULL AND next_query_at IS NOT NULL))
);
-- Chỉ PENDING_OTP -> PENDING/FAILED và PENDING -> COMPLETED/FAILED; trạng thái cuối không đổi.
-- Mọi UPDATE chuyển trạng thái ở ứng dụng còn thêm WHERE status = <trạng thái cũ>.
CREATE FUNCTION interbank_status_guard() RETURNS trigger AS $$
BEGIN
  IF NEW.status IS DISTINCT FROM OLD.status
     AND NOT (OLD.status = 'PENDING_OTP' AND NEW.status IN ('PENDING','FAILED'))
     AND NOT (OLD.status = 'PENDING' AND NEW.status IN ('COMPLETED','FAILED')) THEN
    RAISE EXCEPTION 'interbank transfer %: illegal status change % -> %', OLD.id, OLD.status, NEW.status;
  END IF;
  RETURN NEW;
END; $$ LANGUAGE plpgsql;
CREATE TRIGGER trg_interbank_status_guard
  BEFORE UPDATE ON interbank_transfer FOR EACH ROW EXECUTE FUNCTION interbank_status_guard();

-- Không xóa lệnh; nội dung lệnh không đổi. partner_txn_id, external_name, usage_date chỉ ghi một lần.
CREATE FUNCTION interbank_immutable_guard() RETURNS trigger AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN
    RAISE EXCEPTION 'interbank transfer %: delete is not allowed', OLD.id;
  END IF;
  IF ROW(NEW.id, NEW.direction, NEW.initiator_user_id, NEW.account_id, NEW.bank_code,
         NEW.external_account, NEW.amount, NEW.note, NEW.idempotency_key, NEW.request_hash,
         NEW.created_at)
     IS DISTINCT FROM
     ROW(OLD.id, OLD.direction, OLD.initiator_user_id, OLD.account_id, OLD.bank_code,
         OLD.external_account, OLD.amount, OLD.note, OLD.idempotency_key, OLD.request_hash,
         OLD.created_at)
     OR (OLD.partner_txn_id IS NOT NULL AND NEW.partner_txn_id IS DISTINCT FROM OLD.partner_txn_id)
     OR (OLD.external_name IS NOT NULL AND NEW.external_name IS DISTINCT FROM OLD.external_name)
     OR (OLD.usage_date IS NOT NULL AND NEW.usage_date IS DISTINCT FROM OLD.usage_date) THEN
    RAISE EXCEPTION 'interbank transfer %: immutable column changed', OLD.id;
  END IF;
  RETURN NEW;
END; $$ LANGUAGE plpgsql;
CREATE TRIGGER trg_interbank_immutable
  BEFORE UPDATE OR DELETE ON interbank_transfer FOR EACH ROW EXECUTE FUNCTION interbank_immutable_guard();

CREATE UNIQUE INDEX uq_ib_idem    ON interbank_transfer (initiator_user_id, idempotency_key) WHERE direction = 'OUTBOUND';
CREATE UNIQUE INDEX uq_ib_inbound ON interbank_transfer (bank_code, partner_txn_id) WHERE direction = 'INBOUND';
CREATE INDEX ix_ib_query ON interbank_transfer (next_query_at) WHERE status = 'PENDING' AND NOT manual_review;
CREATE INDEX ix_ib_otp   ON interbank_transfer (otp_expires_at) WHERE status = 'PENDING_OTP';

INSERT INTO account (id, owner_user_id, is_system, account_number, currency, status, balance)
VALUES ('00000000-0000-4000-8000-000000000002', NULL, true, '000000000001', 'VND', 'ACTIVE', 0);

ALTER TABLE ledger_entry ALTER COLUMN transfer_id DROP NOT NULL;
ALTER TABLE ledger_entry ADD COLUMN interbank_transfer_id UUID REFERENCES interbank_transfer(id);
ALTER TABLE ledger_entry ADD COLUMN posting_kind VARCHAR(8) NOT NULL DEFAULT 'ORIGINAL'
  CHECK (posting_kind IN ('ORIGINAL','REVERSAL'));
ALTER TABLE ledger_entry ADD CONSTRAINT ck_ledger_one_ref CHECK (num_nonnulls(transfer_id, interbank_transfer_id) = 1);
ALTER TABLE ledger_entry ADD CONSTRAINT ck_ledger_kind CHECK (transfer_id IS NULL OR posting_kind = 'ORIGINAL');
CREATE UNIQUE INDEX uq_ledger_ib ON ledger_entry (interbank_transfer_id, posting_kind, direction)
  WHERE interbank_transfer_id IS NOT NULL;
-- Cân bằng theo đúng loại tham chiếu; thiếu nhánh này thì tham chiếu NULL sẽ lọt kiểm tra.
-- Bút toán liên ngân hàng cân riêng từng posting_kind (gốc, đảo).
CREATE OR REPLACE FUNCTION ledger_entry_balanced() RETURNS trigger AS $$
DECLARE d NUMERIC; c NUMERIC;
BEGIN
  IF NEW.transfer_id IS NOT NULL THEN
    SELECT COALESCE(SUM(amount) FILTER (WHERE direction='D'),0),
           COALESCE(SUM(amount) FILTER (WHERE direction='C'),0)
      INTO d, c FROM ledger_entry WHERE transfer_id = NEW.transfer_id;
  ELSE
    SELECT COALESCE(SUM(amount) FILTER (WHERE direction='D'),0),
           COALESCE(SUM(amount) FILTER (WHERE direction='C'),0)
      INTO d, c FROM ledger_entry
     WHERE interbank_transfer_id = NEW.interbank_transfer_id AND posting_kind = NEW.posting_kind;
  END IF;
  IF d <> c THEN
    RAISE EXCEPTION 'ledger unbalanced for transfer %', COALESCE(NEW.transfer_id, NEW.interbank_transfer_id);
  END IF;
  -- Bút toán đảo phải là ảnh đối xứng của bút toán gốc: cùng tài khoản, số tiền, tiền tệ, ngược chiều.
  IF NEW.posting_kind = 'REVERSAL' AND NOT EXISTS (
       SELECT 1 FROM ledger_entry o
        WHERE o.interbank_transfer_id = NEW.interbank_transfer_id AND o.posting_kind = 'ORIGINAL'
          AND o.account_id = NEW.account_id AND o.amount = NEW.amount AND o.currency = NEW.currency
          AND o.direction <> NEW.direction) THEN
    RAISE EXCEPTION 'reversal does not match original for transfer %', NEW.interbank_transfer_id;
  END IF;
  RETURN NULL;
END; $$ LANGUAGE plpgsql;

ALTER TABLE notification ALTER COLUMN transfer_id DROP NOT NULL;
ALTER TABLE notification ADD COLUMN interbank_transfer_id UUID REFERENCES interbank_transfer(id);
ALTER TABLE notification ADD COLUMN kind VARCHAR(10);
ALTER TABLE notification ADD CONSTRAINT ck_notification_one_ref CHECK (num_nonnulls(transfer_id, interbank_transfer_id) = 1);
ALTER TABLE notification ADD CONSTRAINT ck_notification_kind CHECK ((interbank_transfer_id IS NULL AND kind IS NULL)
  OR (interbank_transfer_id IS NOT NULL AND kind IS NOT NULL AND kind IN ('SENT','REFUNDED','RECEIVED')));
CREATE UNIQUE INDEX uq_notification_ib ON notification (interbank_transfer_id, account_id, kind)
  WHERE interbank_transfer_id IS NOT NULL;

ALTER TABLE audit_log ADD COLUMN interbank_transfer_id UUID REFERENCES interbank_transfer(id);

CREATE TABLE interbank_reconciliation_item (
  id UUID PRIMARY KEY, type VARCHAR(24) NOT NULL, transfer_id UUID REFERENCES interbank_transfer(id),
  detail VARCHAR(200) NOT NULL, found_at TIMESTAMPTZ NOT NULL DEFAULT now(), resolved_at TIMESTAMPTZ,
  CHECK (type IN ('MISSING_AT_PARTNER','MISSING_AT_BANK','AMOUNT_MISMATCH','STATUS_MISMATCH','CLEARING_BALANCE'))
);
