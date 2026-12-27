# Basic Design (BD): {{Tên feature}}

- Trạng thái: Draft
- Ngày: {{YYYY-MM-DD}}
- Yêu cầu: docs/00-requirements/{{slug}}.md · Plan: docs/plan/{{slug}}.md · ADR: {{liên kết}}

## 1. Mục đích & phạm vi

## 2. Bối cảnh hệ thống
```mermaid
flowchart LR
  Actor --> SystemA --> SystemB
```

## 3. Luồng nghiệp vụ / use case
| UC | Tên | Actor | Mô tả | Ngoại lệ |
|---|---|---|---|---|
| UC-01 | | | | |

## 4. Danh sách API / giao diện
| ID | Phương thức + đường dẫn (hoặc sự kiện) | Mục đích | Actor | Đồng bộ/Bất đồng bộ |
|---|---|---|---|---|
| API-01 | | | | |

## 5. Mô hình dữ liệu
```mermaid
erDiagram
  ENTITY_A ||--o{ ENTITY_B : has
```
- Quy tắc toàn vẹn:
- Dữ liệu nhạy cảm & cách bảo vệ:

## 6. Sequence
### 6.1 Luồng chính
```mermaid
sequenceDiagram
  actor U as Actor
  U->>S: request
  S-->>U: response
```
### 6.2 Luồng lỗi / timeout / retry

## 7. Trạng thái (nếu có vòng đời)
```mermaid
stateDiagram-v2
  [*] --> NEW
```

## 8. Phi chức năng
| Chủ đề | Thiết kế |
|---|---|
| Bảo mật (authN/authZ) | |
| Chống lạm dụng (rate limit, hạn mức, brute-force) | |
| Sự kiện bảo mật được ghi log/audit | |
| Xử lý lỗi bất thường (fail-closed, rollback) | |
| Giao dịch & nhất quán | |
| Idempotency | |
| Hiệu năng | |
| Audit / logging | |
| Monitoring | |

### 8.1 Threat model
| Tài sản | Kẻ tấn công / đường tấn công | Biện pháp | Nhóm (S01–S10) | Rủi ro còn lại |
|---|---|---|---|---|

Nhóm không áp dụng: ghi rõ lý do.

## 9. Truy vết yêu cầu
| Yêu cầu | Thành phần thiết kế | DD | Test case | Trạng thái |
|---|---|---|---|---|
| FR-01 | UC-01, API-01 | | | ✅ đủ / ⚠️ thiếu một phần / ❌ chưa phủ |

## 10. Điểm cần xác nhận (nội dung không có trong nguồn)
| Điểm | Vì sao cần | Ai xác nhận |
|---|---|---|

## 11. Nguồn tham chiếu
| Mục trong tài liệu này | Lấy từ |
|---|---|

## 12. Câu hỏi mở
