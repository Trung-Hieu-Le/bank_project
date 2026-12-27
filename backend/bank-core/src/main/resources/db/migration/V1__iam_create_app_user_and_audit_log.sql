-- iam: người dùng và nhật ký bảo mật (docs/02-dd/iam.md, mục 5.1). Không sửa file này sau khi đã áp dụng.

CREATE TABLE app_user (
  id            UUID         PRIMARY KEY,
  phone         VARCHAR(12)  NOT NULL,
  password_hash VARCHAR(60)  NOT NULL,
  role          VARCHAR(16)  NOT NULL,
  status        VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',
  display_name  VARCHAR(100),
  created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
  updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
  CONSTRAINT uq_app_user_phone UNIQUE (phone),
  CONSTRAINT ck_app_user_phone CHECK (phone ~ '^\+84[35789][0-9]{8}$'),
  CONSTRAINT ck_app_user_role  CHECK (role IN ('CUSTOMER','ADMIN')),
  CONSTRAINT ck_app_user_status CHECK (status IN ('ACTIVE','DISABLED'))
);

CREATE TABLE audit_log (
  id             UUID         PRIMARY KEY,
  occurred_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
  event_type     VARCHAR(40)  NOT NULL,
  result         VARCHAR(16)  NOT NULL,
  user_id        UUID         REFERENCES app_user(id),
  phone_masked   VARCHAR(20),
  correlation_id VARCHAR(64)  NOT NULL,
  detail         VARCHAR(200)
);
CREATE INDEX ix_audit_log_user_time ON audit_log (user_id, occurred_at DESC);
CREATE INDEX ix_audit_log_type_time ON audit_log (event_type, occurred_at DESC);

CREATE FUNCTION audit_log_immutable() RETURNS trigger AS $$
BEGIN RAISE EXCEPTION 'audit_log is append-only'; END; $$ LANGUAGE plpgsql;
CREATE TRIGGER trg_audit_log_immutable
  BEFORE UPDATE OR DELETE ON audit_log
  FOR EACH ROW EXECUTE FUNCTION audit_log_immutable();
