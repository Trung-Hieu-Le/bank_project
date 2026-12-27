# Checklist bảo mật (10 nhóm rủi ro web phổ biến, kiểm tra lần cuối 2026-12-13)

Dùng ở 3 chỗ: **thiết kế** (threat model trong BD/DD), **test** (test bảo mật), **review** (chiều Security). Bỏ mục không áp dụng và ghi rõ "không áp dụng vì...". Mã S01–S10 là mã nội bộ để finding/test/tài liệu cùng trỏ tới.

| Mã | Nhóm | Câu hỏi kiểm tra | Test gợi ý |
|---|---|---|---|
| S01 | Kiểm soát truy cập | Mọi endpoint có authZ ở server? Kiểm tra quyền sở hữu từng tài nguyên (user A không đọc/sửa của B)? Mặc định từ chối? Gọi URL do user cung cấp có danh sách cho phép (SSRF)? | Gọi bằng token của user khác → 403/404; đổi id trong path/body |
| S02 | Cấu hình sai | Debug/actuator/swagger mở ở môi trường thật? CORS, header bảo mật, tài khoản/mật khẩu mặc định, lỗi lộ stack trace/schema? Cấu hình mỗi môi trường tách bạch? | Gọi endpoint quản trị không auth; xem response lỗi |
| S03 | Chuỗi cung ứng phần mềm | Dependency/image/plugin mới có ADR, khóa phiên bản, nguồn tin cậy? Có quét lỗ hổng (`mvn dependency-check`/`npm audit`) và theo dõi bản vá? Pipeline/CI có quyền tối thiểu? | Chạy quét dependency; so sánh lock file |
| S04 | Mật mã | Dữ liệu nhạy cảm mã hóa khi lưu/truyền? Thuật toán chuẩn hiện hành (không MD5/SHA1/ECB, không tự viết)? Khóa ở env/secret manager, có xoay vòng? `SecureRandom` cho giá trị bảo mật? Mật khẩu băm argon2/bcrypt? | Kiểm tra cột nhạy cảm; grep thuật toán yếu |
| S05 | Injection | Truy vấn tham số hóa? Không nối chuỗi vào SQL/lệnh OS/đường dẫn/template/log? Dữ liệu vào được encode khi ra (XSS)? | Payload `' OR 1=1`, `../`, `<script>` ở mọi input |
| S06 | Thiết kế không an toàn | Đã có threat model (tài sản, kẻ tấn công, đường tấn công, biện pháp)? Hạn mức/giới hạn nghiệp vụ chống lạm dụng? Tách đặc quyền? Luồng nhạy cảm có xác thực tăng cường? | Test lạm dụng nghiệp vụ (lặp, vượt hạn mức, đua) |
| S07 | Xác thực | Chống brute-force/credential stuffing (rate limit, khóa tạm)? JWT verify chữ ký + `iss/aud/exp`, thuật toán cố định? Phiên hết hạn/thu hồi được? OTP có TTL, dùng một lần? Thông báo lỗi không lộ tài khoản có tồn tại? | Thử sai mật khẩu nhiều lần; token hết hạn/ký sai |
| S08 | Toàn vẹn phần mềm và dữ liệu | Không deserialize dữ liệu không tin cậy? Artifact/bản cập nhật được kiểm chữ ký/hash? Message/event có kiểm tra nguồn và schema? Dữ liệu quan trọng không sửa được lặng lẽ (bất biến, kiểm tra hash)? | Gửi payload/event sai schema, sai chữ ký |
| S09 | Ghi log và cảnh báo | Sự kiện bảo mật (đăng nhập sai, từ chối quyền, vượt hạn mức, đổi cấu hình) có được ghi kèm ai/khi nào/từ đâu? Log không chứa secret/PII, không bị chèn ký tự điều khiển? Có ngưỡng cảnh báo? | Kiểm tra log sau kịch bản tấn công; log không có chuỗi nhạy cảm |
| S10 | Xử lý tình huống bất thường | Lỗi/exception không bị nuốt? **Fail-closed** (lỗi thì từ chối, không cho qua)? Lỗi giữa chừng không để trạng thái dở (rollback/bù trừ)? Timeout, hết tài nguyên, đầu vào bất thường (null, rỗng, quá lớn) có xử lý? Thông điệp lỗi không lộ nội bộ? | Gây lỗi giữa chừng, tắt dependency, input rỗng/khổng lồ |

## Mức nghiêm trọng gợi ý
- **Blocker**: S01/S04/S05/S07 có đường khai thác trực tiếp; lộ secret; fail-open trên kiểm tra quyền.
- **Major**: thiếu rate limit ở endpoint nhạy cảm; thiếu sự kiện bảo mật; dependency có lỗ hổng đã biết; lỗi nuốt exception ở luồng quan trọng.
- **Minor/Nit**: thiếu header bảo mật phụ, thông điệp lỗi hơi chi tiết.
