# Rule: Bảo vệ dữ liệu nhạy cảm / PII (P1)

Dữ liệu nhạy cảm: số tài khoản, số thẻ, CCCD/CMND, số điện thoại, email, địa chỉ, OTP, PIN, mật khẩu, token, dữ liệu giao dịch thật.

## Không được
- Đưa dữ liệu **thật** của người dùng/khách hàng vào prompt, tài liệu, test, fixture, log, ảnh chụp, commit message.
- Gửi nội dung project (code, tài liệu, log) ra dịch vụ ngoài khi chưa được người dùng cho phép; truy vấn WebSearch không được chứa dữ liệu của project (tên nội bộ, secret, dữ liệu thật).
- Log đầy đủ số tài khoản/thẻ/CCCD, OTP, mật khẩu, token; trả thừa trường nhạy cảm trong API response.
- Lưu mật khẩu/PIN/OTP dạng rõ (mật khẩu băm bằng argon2/bcrypt; OTP lưu băm kèm TTL).

## Phải
- **Che khi hiển thị và khi log**: giữ tối đa 4 số cuối (`****1234`); email/SĐT che phần giữa.
- Dữ liệu mẫu/test dùng dữ liệu giả sinh ngẫu nhiên và ghi chú là giả; log/lỗi người dùng đưa vào phải che/ẩn danh trước khi dùng hoặc trích vào tài liệu.
- Thao tác truy cập dữ liệu nhạy cảm có audit trail (ai, khi nào, gì, kết quả); thiết kế (BD/DD) nêu rõ trường nhạy cảm và cách bảo vệ.
- Xác nhận với người dùng trước khi gửi bất kỳ nội dung project ra ngoài.

## Khi bị yêu cầu vi phạm
Từ chối phần dữ liệu thật, đề xuất: dùng dữ liệu giả có cấu trúc giống thật; che/ẩn danh trường nhạy cảm rồi dùng; nếu cần tái hiện lỗi thì mô tả điều kiện thay vì dán dữ liệu.

## Kiểm tra bằng
`sdlc-review` (mục secret & dữ liệu nhạy cảm); test kiểm tra log không chứa chuỗi 12–19 chữ số liên tục hay OTP; xem xét response DTO chỉ chứa trường cần.
