-- interbank-transfer R17: đối soát so lại ngày của điểm lệch còn mở và không bỏ ngày thiếu sao kê.
-- Chỉ tiến; không sửa V1-V10.

-- Ngày (giờ Việt Nam) của dòng sao kê, cho điểm lệch không gắn với lệnh nào.
ALTER TABLE interbank_reconciliation_item ADD COLUMN statement_day DATE;

-- Một dòng duy nhất: ngày cũ nhất mà lần chạy sau còn phải so.
CREATE TABLE interbank_reconciliation_state (
  id           BOOLEAN PRIMARY KEY DEFAULT TRUE CHECK (id),
  compare_from DATE NOT NULL
);
