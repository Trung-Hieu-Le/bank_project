-- internal-transfer T3b (DD §5.1): sổ cái bất biến và cân bằng, hạn mức ngày, idempotency, audit mở rộng.
-- event_publication (outbox Modulith) thêm ở V4 sau khi ADR-0012 được xác minh.

CREATE TABLE ledger_entry (
  id          UUID          PRIMARY KEY,
  transfer_id UUID          NOT NULL REFERENCES transfer(id),
  account_id  UUID          NOT NULL REFERENCES account(id),
  direction   CHAR(1)       NOT NULL,
  amount      NUMERIC(19,4) NOT NULL,
  currency    CHAR(3)       NOT NULL,
  created_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
  CONSTRAINT ck_ledger_direction CHECK (direction IN ('D','C')),
  CONSTRAINT ck_ledger_amount CHECK (amount > 0),
  CONSTRAINT ck_ledger_scale CHECK (currency <> 'VND' OR amount = trunc(amount)),
  CONSTRAINT uq_ledger_transfer_direction UNIQUE (transfer_id, direction)
);
CREATE INDEX ix_ledger_account_time ON ledger_entry (account_id, created_at DESC, id DESC);

-- Bất biến: không UPDATE/DELETE (như audit_log)
CREATE FUNCTION ledger_entry_immutable() RETURNS trigger AS $$
BEGIN RAISE EXCEPTION 'ledger_entry is append-only'; END; $$ LANGUAGE plpgsql;
CREATE TRIGGER trg_ledger_entry_immutable
  BEFORE UPDATE OR DELETE ON ledger_entry
  FOR EACH ROW EXECUTE FUNCTION ledger_entry_immutable();

-- Cân bằng: tổng nợ = tổng có theo lệnh, kiểm lúc COMMIT
CREATE FUNCTION ledger_entry_balanced() RETURNS trigger AS $$
DECLARE d NUMERIC; c NUMERIC;
BEGIN
  SELECT COALESCE(SUM(amount) FILTER (WHERE direction='D'),0),
         COALESCE(SUM(amount) FILTER (WHERE direction='C'),0)
    INTO d, c FROM ledger_entry WHERE transfer_id = NEW.transfer_id;
  IF d <> c THEN RAISE EXCEPTION 'ledger unbalanced for transfer %', NEW.transfer_id; END IF;
  RETURN NULL;
END; $$ LANGUAGE plpgsql;
CREATE CONSTRAINT TRIGGER trg_ledger_entry_balanced
  AFTER INSERT ON ledger_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION ledger_entry_balanced();

CREATE TABLE daily_usage (
  user_id    UUID          NOT NULL REFERENCES app_user(id),
  usage_date DATE          NOT NULL,
  amount     NUMERIC(19,4) NOT NULL DEFAULT 0,
  CONSTRAINT pk_daily_usage PRIMARY KEY (user_id, usage_date),
  CONSTRAINT ck_daily_usage_amount CHECK (amount >= 0)
);

CREATE TABLE idempotency_record (
  principal_id    UUID         NOT NULL REFERENCES app_user(id),
  idempotency_key VARCHAR(64)  NOT NULL,
  request_hash    CHAR(64)     NOT NULL,
  state           VARCHAR(16)  NOT NULL,
  http_status     INTEGER,
  response_body   TEXT,
  attempt_id      UUID         NOT NULL,
  transfer_ref    UUID         REFERENCES transfer(id) DEFERRABLE INITIALLY DEFERRED,
  created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
  expires_at      TIMESTAMPTZ  NOT NULL,
  CONSTRAINT pk_idempotency PRIMARY KEY (principal_id, idempotency_key),
  CONSTRAINT ck_idempotency_state CHECK (state IN ('IN_PROGRESS','DONE')),
  CONSTRAINT ck_idempotency_done CHECK (state <> 'DONE' OR http_status IS NOT NULL)
);
CREATE INDEX ix_idempotency_expires ON idempotency_record (expires_at);
CREATE INDEX ix_idempotency_stale ON idempotency_record (created_at) WHERE state = 'IN_PROGRESS';

-- audit_log của iam: thêm cột, không tạo lại bảng (trigger bất biến vẫn áp dụng)
ALTER TABLE audit_log ADD COLUMN transfer_id UUID REFERENCES transfer(id);
ALTER TABLE audit_log ADD COLUMN client_ip   VARCHAR(45);
CREATE INDEX ix_audit_log_transfer ON audit_log (transfer_id);
