# Rule: Bảo mật ứng dụng (P1 và P2)

Chi tiết câu hỏi kiểm tra từng nhóm (S01–S10): `.claude/skills/sdlc-review/references/security.md`. Rule này chỉ giữ ranh giới bắt buộc.

## P1: Không được
- Endpoint không có kiểm tra quyền ở server, hoặc tin quyền do client gửi; trả/sửa tài nguyên mà không kiểm tra chủ sở hữu.
- Nối chuỗi vào SQL/lệnh OS/đường dẫn/template từ dữ liệu đầu vào; deserialize dữ liệu không tin cậy.
- Tự viết thuật toán mật mã; dùng MD5/SHA-1/ECB; sinh giá trị bảo mật bằng `Random`.
- Cho kiểm tra bảo mật **fail-open**: lỗi, exception hay timeout phải dẫn tới từ chối, không cho qua.
- Mở debug/actuator/swagger không xác thực ở cấu hình dùng chung hoặc production.

## P2: Phải
- Luồng ghi tiền/dữ liệu nhạy cảm và API công khai có **threat model** trong BD/DD (tài sản, kẻ tấn công, đường tấn công, biện pháp) trước khi code.
- Validate input ở server, encode khi ra, tham số hóa truy vấn, quyền tối thiểu, mặc định từ chối.
- Endpoint xác thực/OTP/chuyển tiền có chống brute-force/lạm dụng (rate limit, hạn mức) hoặc ghi rõ vì sao chưa cần.
- Sự kiện bảo mật (đăng nhập sai, từ chối quyền, vượt hạn mức) được ghi log/audit, không chứa secret/PII.
- Dependency/image mới có ADR, khóa phiên bản; quét lỗ hổng trước khi báo xong.
- Mọi feature có test bảo mật ít nhất cho S01 (truy cập chéo chủ) và S05 (input độc hại) ở endpoint mới.

## Khi bị yêu cầu vi phạm
Từ chối phần vi phạm, nêu rủi ro một câu, đề xuất thay thế: ví dụ "bỏ kiểm tra quyền cho nhanh" → thêm kiểm tra chủ sở hữu và một test; "tắt xác thực để demo" → profile `demo` có tài khoản giả, không phải production.

## Kiểm tra bằng
`sdlc-review` (chiều Security, theo `references/security.md`); mục Threat model trong BD/DD (`sdlc-doc-review`); test bảo mật trong `docs/04-test/<slug>.md`. Chưa có hook cứng, ngoài `guard-secrets` cho secret.
