# Detail Design (DD): {{Tên feature}}

- Trạng thái: Draft
- Ngày: {{YYYY-MM-DD}}
- BD: docs/01-bd/{{slug}}.md

## 1. Cấu trúc code
| Module/package | Thành phần (class/interface) | Trách nhiệm |
|---|---|---|

```mermaid
classDiagram
  class ServiceA
  class RepositoryA
  ServiceA --> RepositoryA
```

## 2. API chi tiết
### API-01: {{METHOD /path}}
- Mục đích:
- Auth / quyền:
- Header bắt buộc:
- Request
  | Field | Kiểu | Bắt buộc | Ràng buộc | Mô tả |
  |---|---|---|---|---|
- Ví dụ request:
```json
{}
```
- Response thành công (HTTP 200):
```json
{}
```
- Lỗi: xem mục 4.

## 3. Validation & quy tắc nghiệp vụ
| # | Quy tắc | Thứ tự kiểm tra | Lỗi trả về |
|---|---|---|---|

## 4. Error code
| Mã | HTTP | Khi nào | Client xử lý |
|---|---|---|---|

## 5. Dữ liệu
### 5.1 DDL
```sql
-- bảng, khóa, ràng buộc, index
```
### 5.2 Migration
- Tên file, thứ tự, rollback:
### 5.3 Truy vấn chính
| Truy vấn | Index dùng | Ghi chú hiệu năng |
|---|---|---|

## 6. Giao dịch & đồng thời
- Ranh giới transaction:
- Mức cô lập / khóa:
- Idempotency:
- Retry / timeout / bù trừ:

## 7. Sự kiện & tích hợp
| Topic/giao thức | Key | Schema | Bảo đảm | Lỗi/DLQ |
|---|---|---|---|---|

## 8. Cấu hình (chỉ tên biến, không giá trị)
| Biến môi trường | Ý nghĩa | Mặc định an toàn |
|---|---|---|

## 9. Logging / audit / metric / bảo mật chi tiết
- Biện pháp của Threat model (BD 8.1) → nơi thực thi, thuật toán/TTL, fail-closed, rate limit:
- Sự kiện bảo mật được ghi (đăng nhập sai, từ chối quyền, vượt hạn mức), ngưỡng cảnh báo:
| Sự kiện | Trường | Che dữ liệu | Metric |
|---|---|---|---|

## 10. Kế hoạch test mức cao
| Tình huống | Loại test | Liên quan |
|---|---|---|

## 11. Câu hỏi mở
