-- internal-transfer T3a (DD §5.1): account, transfer, trạng thái cuối bất biến.
-- Tiền NUMERIC(19,4) + CHECK scale VND (ADR-0001).

CREATE TABLE account (
  id              UUID          PRIMARY KEY,
  owner_user_id   UUID          REFERENCES app_user(id),
  is_system       BOOLEAN       NOT NULL DEFAULT false,
  account_number  VARCHAR(12)   NOT NULL,
  currency        CHAR(3)       NOT NULL DEFAULT 'VND',
  status          VARCHAR(16)   NOT NULL DEFAULT 'ACTIVE',
  balance         NUMERIC(19,4) NOT NULL DEFAULT 0,
  created_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
  updated_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
  CONSTRAINT uq_account_number UNIQUE (account_number),
  CONSTRAINT ck_account_number CHECK (account_number ~ '^[0-9]{12}$'),
  CONSTRAINT ck_account_status CHECK (status IN ('ACTIVE','CLOSED')),
  CONSTRAINT ck_account_balance CHECK (is_system OR balance >= 0),
  CONSTRAINT ck_account_owner CHECK (is_system = (owner_user_id IS NULL)),
  CONSTRAINT ck_account_scale CHECK (currency <> 'VND' OR balance = trunc(balance))
);
CREATE INDEX ix_account_owner ON account (owner_user_id);

CREATE TABLE transfer (
  id                     UUID          PRIMARY KEY,
  initiator_user_id      UUID          REFERENCES app_user(id),  -- NULL = SYSTEM (lệnh seed)
  source_account_id      UUID          NOT NULL REFERENCES account(id),
  destination_account_id UUID          REFERENCES account(id),
  destination_number     VARCHAR(12)   NOT NULL,
  amount                 NUMERIC(19,4) NOT NULL,
  currency               CHAR(3)       NOT NULL DEFAULT 'VND',
  note                   VARCHAR(140),
  status                 VARCHAR(16)   NOT NULL,
  error_code             VARCHAR(40),
  otp_expires_at         TIMESTAMPTZ,
  created_at             TIMESTAMPTZ   NOT NULL DEFAULT now(),
  completed_at           TIMESTAMPTZ,
  CONSTRAINT ck_transfer_status CHECK (status IN ('PENDING_OTP','COMPLETED','FAILED')),
  CONSTRAINT ck_transfer_amount CHECK (amount > 0),
  CONSTRAINT ck_transfer_scale CHECK (currency <> 'VND' OR amount = trunc(amount)),
  CONSTRAINT ck_transfer_error CHECK ((status = 'FAILED') = (error_code IS NOT NULL)),
  CONSTRAINT ck_transfer_completed CHECK ((status = 'COMPLETED') = (completed_at IS NOT NULL)),
  CONSTRAINT ck_transfer_dest_when_done CHECK (status <> 'COMPLETED' OR destination_account_id IS NOT NULL),
  CONSTRAINT ck_transfer_distinct CHECK (destination_account_id IS NULL OR destination_account_id <> source_account_id),
  CONSTRAINT ck_transfer_otp_expiry CHECK (status <> 'PENDING_OTP' OR otp_expires_at IS NOT NULL)
);
CREATE INDEX ix_transfer_initiator_time ON transfer (initiator_user_id, created_at DESC);
CREATE INDEX ix_transfer_pending_otp ON transfer (otp_expires_at) WHERE status = 'PENDING_OTP';

-- Trạng thái cuối không đổi (FR-08): DB chặn đè COMPLETED/FAILED
CREATE FUNCTION transfer_status_guard() RETURNS trigger AS $$
BEGIN
  IF OLD.status IN ('COMPLETED','FAILED') AND NEW.status IS DISTINCT FROM OLD.status THEN
    RAISE EXCEPTION 'transfer % is final (%)', OLD.id, OLD.status;
  END IF;
  RETURN NEW;
END; $$ LANGUAGE plpgsql;
CREATE TRIGGER trg_transfer_status_guard
  BEFORE UPDATE ON transfer FOR EACH ROW EXECUTE FUNCTION transfer_status_guard();
