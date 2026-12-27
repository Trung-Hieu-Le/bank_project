---
name: sdlc-code
description: Cài đặt code theo DD đã duyệt, đúng convention của project, từng bước nhỏ kiểm chứng được. Chỉ chạy khi BD và DD đều Approved.
argument-hint: <feature-slug> [task-id]
---

# sdlc-code

## Điều kiện bắt buộc
Mở `docs/01-bd/<slug>.md` và `docs/02-dd/<slug>.md`: cả hai phải có `Trạng thái: Approved`. Không thì **dừng**, nói rõ thiếu gì, không viết code.

## Đọc trước
- `CLAUDE.md` (stack, phiên bản, convention, lệnh build/test), `.claude/rules/*.md`, plan và ADR liên quan.
- Tra tài liệu chính thức (context7/WebSearch) cho API của thư viện ở đúng phiên bản đã chốt; không viết theo API cũ từ trí nhớ.

- Tìm **file mẫu cùng pattern** trong codebase (controller/service/repository/test tương tự) và bám theo; không dùng convention "trung bình Internet".

## Việc làm
1. Chọn **một** task từ plan (hoặc `task-id`), theo thứ tự phụ thuộc; một task nhỏ = một lượt. Khai báo trước **file được phép sửa/tạo**; cần đụng file ngoài danh sách thì nói rõ lý do.
2. Cài đặt **đúng DD**: cấu trúc, tên, validation, error code, DDL/migration. DD sai hoặc thiếu → dừng, hỏi, cập nhật DD (xin duyệt lại), rồi mới code tiếp.
3. Tuân thủ convention của `CLAUDE.md`. Không thêm dependency chưa có ADR. Không đưa secret vào code: cấu hình qua biến môi trường, cập nhật `.env.example`.
4. Viết kèm test cho logic mới (hoặc để `sdlc-test` nếu plan chia tách), chạy build + test sau mỗi task.
5. Không refactor ngoài phạm vi task. Gặp method/thư viện lạ thì tra docs chính thức, đừng đoán API.
   - Test đỏ: dán lỗi + stack trace đầy đủ để phân tích, sửa theo nguyên nhân gốc. Quá 2–3 vòng chưa rõ nguyên nhân → **dừng** và báo (`ai-discipline.md` mục 6), hoặc chuyển `sdlc-debug`.
   - Phần nhạy cảm (tiền, auth, crypto, phân quyền, transaction, migration): đánh dấu "cần soi kỹ" trong báo cáo cuối task và đảm bảo có test chuyên biệt.
6. Cập nhật tài liệu nếu hành vi lệch DD (và nói rõ).
7. Cuối mỗi task: tự giải thích được từng phần đã viết (chỗ nào chưa chắc thì nói), báo kết quả build/test thật (kể cả lỗi), liệt kê file đã đổi, **đề xuất** commit message. Không tự commit.

## Đầu ra
Code + migration + cấu hình mẫu, build và test pass.

## Gate
Test xanh cho phần vừa làm; còn lỗi thì không báo hoàn thành. Hoàn tất toàn bộ task → đề xuất `sdlc-test` (nếu còn thiếu) rồi `sdlc-review`.

## Không được
Code khi BD/DD chưa `Approved`; làm nhiều task một lượt; sửa file ngoài danh sách đã khai báo mà không nói; thêm dependency chưa có ADR; hardcode secret; tự commit; báo xong khi build/test đỏ.

## Checklist trước khi báo xong (mỗi task)
- [ ] Khớp DD (tên, validation, mã lỗi, DDL); lệch thì đã cập nhật tài liệu
- [ ] Build + test chạy thật, kết quả đính kèm
- [ ] Không secret, không dữ liệu thật; biến mới đã vào `.env.example`
- [ ] Giải thích được từng phần; vùng nhạy cảm đã đánh dấu "cần soi kỹ"
- [ ] Danh sách file đổi + đề xuất commit message
