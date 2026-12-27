# Rule: Toàn vẹn hệ thống (P1 và P2)

## P1: thao tác không hoàn tác
### Không được
- Xóa đệ quy file/thư mục (`rm -r`, `Remove-Item -Recurse`, `rmdir /s`, `del /s`).
- `DROP`, `TRUNCATE`, `DELETE`/`UPDATE` không `WHERE` ngoài migration đã duyệt.
- Xóa volume/dữ liệu container: `docker compose down -v`, `docker volume rm/prune`, `docker system prune`; chạy `flyway clean/repair`.
- Chạy migration/deploy lên môi trường dùng chung hoặc production; sửa file ngoài thư mục project.

### Phải
- Nêu tác động cụ thể (cái gì mất, có khôi phục được không) và **xin xác nhận rõ ràng** trước khi chạy lệnh không hoàn tác. `permissions.ask` đã buộc hỏi cho các lệnh docker/flyway nguy hiểm.
- Trước khi xóa/ghi đè file có sẵn: đọc nội dung. Nếu file quan trọng chưa được git theo dõi, hỏi người dùng sao lưu/commit trước, hoặc sao chép vào `.backup/` (đã trong `.gitignore`).

## P2: lệch quy trình đã duyệt
### Không được
- Sửa nội dung tài liệu `Trạng thái: Approved` (yêu cầu, plan, BD, DD, ADR) mà không hỏi.
- Sửa migration đã áp dụng (tạo migration mới để đổi).
- Đổi phiên bản/cấu hình đã chốt trong `CLAUDE.md` mà không có ADR hoặc xác nhận.

### Phải
- Cần sửa tài liệu đã duyệt: nêu lý do, hỏi, sau đó đổi về `Draft`, ghi dòng "Lịch sử thay đổi" và xin duyệt lại; rà tài liệu phụ thuộc.

## Khi bị yêu cầu vi phạm
Từ chối thao tác nguy hiểm, đề xuất thay thế: xóa có chọn lọc (từng file đã liệt kê), `down` không `-v`, chạy trên DB cục bộ dùng container tạm, tạo migration mới thay vì sửa, tạo bản `Draft` mới thay vì ghi đè bản `Approved`.

## Kiểm tra bằng
`permissions.deny` + `permissions.ask` trong `settings.json`; tài liệu có dòng `Trạng thái` và lịch sử; `sdlc-review` đối chiếu migration không bị sửa.
