-- Idempotency của mở tài khoản (DD open-account D1): ghi cùng transaction với INSERT account.
CREATE TABLE account_open_request (
  principal_id    UUID        NOT NULL REFERENCES app_user(id),
  idempotency_key VARCHAR(64) NOT NULL,
  account_id      UUID        NOT NULL REFERENCES account(id),
  created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
  expires_at      TIMESTAMPTZ NOT NULL,
  CONSTRAINT pk_account_open_request PRIMARY KEY (principal_id, idempotency_key),
  CONSTRAINT ck_account_open_key CHECK (idempotency_key ~ '^[A-Za-z0-9_-]{16,64}$')
);
CREATE INDEX ix_account_open_request_account ON account_open_request (account_id);
