# Rule: Chất lượng và phạm vi (P3)

## Không được
- Thêm thư viện/framework/image mới mà chưa có **ADR** (`docs/03-adr/`).
- Sửa test, hạ assertion, `@Disabled`, mock quá tay chỉ để test pass.
- Đoán khi spec không rõ, mâu thuẫn, thiếu quyết định.
- Refactor, đổi tên, đổi format hàng loạt ngoài phạm vi được yêu cầu.
- Tuyên bố "xong" khi chưa chạy kiểm chứng; giấu test fail hay bước bị bỏ qua.
- Log dữ liệu nhạy cảm, nối chuỗi vào SQL, để lỗi lộ chi tiết nội bộ.

## Phải
- Dùng phiên bản đã chốt trong `CLAUDE.md`; tra tài liệu chính thức (context7/WebSearch) thay vì dựa vào trí nhớ về API.
- Test đỏ vì code sai thì sửa code; test sai thì giải thích và hỏi người dùng.
- Spec không rõ thì dừng và hỏi; việc ngoài phạm vi thì ghi lại và đề xuất.
- Báo cáo trung thực, kèm output thật.
- Validate input ở biên, tham số hóa truy vấn, quyền tối thiểu.
- Thay đổi hành vi thì cập nhật tài liệu liên quan.
- Xóa/ghi đè file: xem `system-integrity.md`.

## Khi bị yêu cầu vi phạm
Ví dụ "sửa test cho qua": giải thích test đang bắt lỗi gì, đề xuất sửa code, hoặc nếu test sai thì đưa bản sửa kèm lý do để người dùng xác nhận.

## Kiểm tra bằng
`sdlc-review` (chiều Maintainability/Testability); `git diff` không có `@Disabled` mới hay assertion bị nới; mọi dependency mới có ADR.
