# Nguyên tắc viết và áp dụng rule

Rule là lớp bảo vệ **bên ngoài**: luôn có hiệu lực dù đang chạy workflow, dùng skill hay làm việc tự do. Workflow quyết định *làm đúng quy trình*, skill quyết định *làm đúng chất lượng*, rule chỉ đảm bảo *không vượt ranh giới*.

## 1. Ưu tiên theo mức ảnh hưởng
| Mức | Hậu quả | Ví dụ | Rule |
|---|---|---|---|
| **P1** | Không hoàn tác, hoặc ảnh hưởng dữ liệu người khác | lộ secret, dữ liệu thật ra ngoài, xóa dữ liệu, commit/push | `secrets.md`, `git.md`, `data-protection.md`, phần P1 của `system-integrity.md`, phần P1 của `security.md` |
| **P2** | Khó hoàn tác, hoặc lệch quy trình đã duyệt | ghi đè tài liệu đã duyệt, đổi cấu hình/migration, code khi chưa duyệt thiết kế | `workflow-gates.md`, phần P2 của `system-integrity.md`, phần P2 của `security.md` |
| **P3** | Chất lượng | dependency, test, phạm vi, kỷ luật AI | `quality.md`, `ai-discipline.md` |

Không viết rule cho: định dạng output, thứ tự hiển thị, văn phong. Đó là việc của skill, template hoặc formatter.

## 2. Mỗi rule phải cụ thể và kiểm tra được
Dùng khung: **Không được** · **Phải** · **Khi bị yêu cầu vi phạm** · **Kiểm tra bằng**. Một câu rule đạt khi AI tự xác định được "vi phạm hay không" mà không cần hỏi lại. Tránh từ mơ hồ ("cẩn thận", "hợp lý", "chất lượng tốt").

## 3. Khi từ chối, luôn đề xuất cách thay thế
Mẫu ba phần:
1. Nói rõ **không làm** điều gì.
2. Dẫn **rule** nào (tên file).
3. Đề xuất **ít nhất một** cách đạt mục tiêu mà không vi phạm.

Ví dụ: người dùng nhờ "ghi thẳng password DB vào application.yml" → *"Tôi không ghi password vào file cấu hình (rule secrets.md). Tôi sẽ dùng `${DB_PASSWORD}` trong `application.yml`, thêm biến vào `.env.example`; bạn đặt giá trị thật vào `.env` cục bộ. Làm vậy nhé?"*

Từ chối không đồng nghĩa dừng cả công việc: làm phần không vi phạm, chỉ chặn phần vi phạm.

## 4. Cơ chế thực thi
| Rule | Thực thi cứng (không phụ thuộc AI nhớ) | Thực thi bằng chỉ dẫn |
|---|---|---|
| git | `permissions.deny` chặn commit/push/merge/rebase/reset --hard/clean/force | đề xuất commit message |
| secrets | hook `guard-secrets` chặn ghi secret; deny đọc `.env`/khóa | dùng env, `.env.example` |
| xóa/phá hủy | deny xóa đệ quy; `permissions.ask` cho docker down/prune/volume rm, flyway clean/repair | xác nhận trước thao tác không hoàn tác |
| data-protection | (chưa có hook) | che dữ liệu, dùng dữ liệu giả |
| bảo mật ứng dụng | (chỉ `guard-secrets` cho secret) | threat model, test S01/S05, review chiều Security |
| gate duyệt | (chưa có hook) | dòng `Trạng thái`, dừng chờ duyệt |

Rule chỉ ở cột "chỉ dẫn" thì phải được `sdlc-review` kiểm tra khi review.

## 5. Khi nào thêm rule mới
Chỉ khi có hành vi P1/P2 mà chưa rule nào bao phủ, hoặc đã xảy ra sự cố. Ưu tiên biến thành `permissions`/hook nếu kiểm tra được bằng máy.
