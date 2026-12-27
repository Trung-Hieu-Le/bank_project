---
name: sdlc-dd
description: Viết Detail Design (DD, thiết kế chi tiết) từ BD đã duyệt: class/package, API chi tiết, DDL/SQL, validation, error code, giao dịch và khóa. Dùng sau sdlc-bd, trước khi code.
argument-hint: <feature-slug>
---

# sdlc-dd (Detail Design)

## Đọc trước
- `CLAUDE.md` (stack, convention, cấu trúc module), `.claude/rules/*.md`.
- `docs/01-bd/<slug>.md` phải `Approved`. Chưa duyệt thì dừng.

## Việc làm
Đặc tả đủ chi tiết để người khác code mà không phải đoán:
1. **Cấu trúc code**: module/package, class/interface chính, trách nhiệm, phụ thuộc (theo convention trong `CLAUDE.md`).
2. **API chi tiết** cho từng API của BD: đường dẫn, method, header, request/response (field, kiểu, ràng buộc, ví dụ JSON), mã HTTP, cơ chế auth.
3. **Validation & quy tắc nghiệp vụ**: từng điều kiện, thứ tự kiểm tra, thông điệp lỗi.
4. **Error code**: bảng mã lỗi, HTTP status, khi nào xảy ra, client xử lý thế nào.
5. **Dữ liệu**: DDL đầy đủ (kiểu, khóa, ràng buộc, index, partition nếu có), migration, truy vấn chính + ghi chú hiệu năng.
6. **Giao dịch & đồng thời**: ranh giới transaction, mức cô lập, cơ chế khóa, idempotency key, xử lý retry/timeout, thứ tự ghi.
7. **Sự kiện/tích hợp**: tên topic/giao thức, schema message, key, bảo đảm giao nhận, xử lý lỗi/DLQ.
8. **Cấu hình**: tên biến môi trường (không giá trị), feature flag.
9. **Logging/audit/metric**: sự kiện nào, trường nào, che dữ liệu nhạy cảm; **sự kiện bảo mật** (đăng nhập sai, từ chối quyền, vượt hạn mức) ghi gì, ngưỡng cảnh báo.
9b. **Bảo mật chi tiết** (mục 9 của DD, theo `sdlc-review/references/security.md`): ánh xạ từng biện pháp của Threat model trong BD → nơi thực thi trong code (filter, annotation, check ở use case), thuật toán/độ dài khóa/TTL, xử lý lỗi **fail-closed**, rate limit.
10. **Kế hoạch test** mức cao: các tình huống chính cần `sdlc-test` phủ.
11. Ghi vào `docs/02-dd/<slug>.md` theo `templates/dd.md`, `Trạng thái: Draft`. Điểm BD chưa đủ → ghi `[CẦN BỔ SUNG]` + "Câu hỏi mở" và hỏi người dùng; không tự đặt số liệu/tên field/mã lỗi không có nguồn.
12. Tên field/kiểu/API/mã lỗi phải **khớp BD** và `docs/glossary.md`; thêm cột truy vết FR/NFR → API/bảng/test ở mục truy vết.
13. Chạy `sdlc-doc-review` (subagent `doc-reviewer`) trước khi xin duyệt; xử lý hết điểm 🔴.

## Đầu ra
`docs/02-dd/<slug>.md`.

## Gate
Dừng chờ duyệt. Duyệt xong mới đổi `Approved`. Chỉ khi BD và DD cùng `Approved` mới được chạy `sdlc-code`.

## Không được
Viết khi BD chưa `Approved`; để người code phải đoán (thiếu kiểu, ràng buộc, mã lỗi); đặt giá trị cấu hình/secret thật; mâu thuẫn BD hoặc ADR.

## Checklist trước khi báo xong
- [ ] Mỗi API của BD có request/response, mã lỗi, auth đầy đủ
- [ ] DDL có kiểu, khóa, ràng buộc, index; migration đánh số
- [ ] Ranh giới transaction, khóa, idempotency, retry/timeout đã chốt
- [ ] Mỗi biện pháp trong Threat model của BD có nơi thực thi cụ thể; lỗi bất thường fail-closed
- [ ] Tên field/kiểu/mã lỗi khớp BD và glossary; truy vết FR/NFR → API/bảng/test
- [ ] `sdlc-doc-review` đã chạy, không còn 🔴
