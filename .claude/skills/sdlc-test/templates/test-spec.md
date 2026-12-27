# Đặc tả test: {{Tên feature}}

- Trạng thái: Draft
- Ngày: {{YYYY-MM-DD}}
- BD: docs/01-bd/{{slug}}.md · DD: docs/02-dd/{{slug}}.md

## 1. Chiến lược
| Tầng | Công cụ | Phạm vi | Ghi chú |
|---|---|---|---|
| Unit | | | |
| Integration | | | |
| Contract / API | | | |
| Hiệu năng | | | |

## 2. Test case
| ID | Yêu cầu / quy tắc / mã lỗi | Điều kiện đầu | Bước | Kết quả mong đợi | Nguồn của kỳ vọng (BD/DD mục) | Tầng | Tự động | Trạng thái |
|---|---|---|---|---|---|---|---|---|
| TC-01 | FR-01 | | | | DD §3.2 | Unit | Có | |

Nhóm cần phủ: đường chính · biên/giá trị đặc biệt · mỗi mã lỗi · đồng thời/race · idempotency/retry · phân quyền · dữ liệu nhạy cảm không lộ.

## 3. Dữ liệu test
- Cách tạo, cách dọn:

## 4. Kịch bản hiệu năng (nếu có)
| Kịch bản | Tải | Chỉ tiêu (p95, lỗi %) | Kết quả |
|---|---|---|---|

## 5. Kết quả chạy
| Ngày | Lệnh | Pass | Fail | Skip | Coverage |
|---|---|---|---|---|---|

## 6. Test chưa tự động hóa & lý do
