-- interbank-transfer T12 + T14: khóa khử trùng cho dòng lệch đối soát và correlationId của lệnh.
-- Chỉ tiến; không sửa V1-V9.

-- Đối soát chạy định kỳ và trên nhiều instance: mỗi (loại, khóa) chỉ có một dòng còn mở.
ALTER TABLE interbank_reconciliation_item ADD COLUMN item_key VARCHAR(100);
UPDATE interbank_reconciliation_item SET item_key = id::text WHERE item_key IS NULL;
ALTER TABLE interbank_reconciliation_item ALTER COLUMN item_key SET NOT NULL;
CREATE UNIQUE INDEX uq_reconciliation_open
  ON interbank_reconciliation_item (type, item_key) WHERE resolved_at IS NULL;
CREATE INDEX ix_reconciliation_open_found
  ON interbank_reconciliation_item (found_at DESC, id) WHERE resolved_at IS NULL;

-- Truy vấn lại (chạy nền) dùng lại correlationId của request đã gửi lệnh (NFR-04).
ALTER TABLE interbank_transfer ADD COLUMN correlation_id VARCHAR(64);
CREATE INDEX ix_ib_created ON interbank_transfer (created_at);
