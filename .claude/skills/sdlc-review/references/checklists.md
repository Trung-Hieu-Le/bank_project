# Checklist review chi tiết

Dùng theo chiều. Chỉ báo mục nào thực sự vi phạm, kèm `file:dòng` và kịch bản.

## 1. Correctness (30%)
- [ ] Edge case: null/rỗng, biên (0, âm, max), trùng lặp, nhiều bản ghi, múi giờ, làm tròn.
- [ ] Xử lý lỗi: không `catch` rỗng, không nuốt exception, lỗi một phần được xử lý, không trả 200 khi thất bại.
- [ ] Logic khớp BD/DD/yêu cầu (đối chiếu từng quy tắc và mã lỗi).
- [ ] TOCTOU: "kiểm tra rồi mới làm" thay vì "làm rồi bắt lỗi" (vd `exists` rồi `insert` thay vì unique constraint + bắt vi phạm).
- [ ] Đồng thời: race condition, đọc-sửa-ghi không khóa/không version, ranh giới `@Transactional` (gọi nội bộ cùng class bỏ qua proxy, transaction quá rộng/hẹp), thứ tự khóa gây deadlock.
- [ ] Idempotency & retry: gửi lại không tạo bản ghi/tác dụng phụ thứ hai.
- [ ] Gọi API/method có thật ở đúng phiên bản (nghi hallucination), không dùng API đã bỏ.
- [ ] Số học tiền: không `double/float`, scale/RoundingMode rõ, so sánh `BigDecimal` bằng `compareTo`.

## 2. Security (25%)
Chi tiết theo nhóm S01–S10: `references/security.md`. Các mục dưới là phần kiểm tra nhanh.
- [ ] AuthN/AuthZ ở mọi đường vào; kiểm tra quyền sở hữu tài nguyên (IDOR: user A đọc/sửa tài nguyên user B).
- [ ] Validate input ở server (kiểu, độ dài, miền giá trị); không tin client.
- [ ] Truy vấn tham số hóa; không nối chuỗi SQL/lệnh/đường dẫn (injection, path traversal); SSRF khi gọi URL do user cung cấp.
- [ ] Mass assignment: không bind thẳng request vào entity.
- [ ] Không hardcode secret; không log secret/PII (số tài khoản, thẻ, CCCD, OTP, token); lỗi không lộ stack trace/schema.
- [ ] Mật khẩu băm bằng thuật toán chuyên dụng (bcrypt/argon2); JWT verify chữ ký + claim (iss, aud, exp), thuật toán cố định; ngẫu nhiên bảo mật dùng `SecureRandom`; không tự viết crypto.
- [ ] Rate limit/chống brute-force trên endpoint công khai và nhạy cảm; CORS chặt; header bảo mật.
- [ ] Fail-closed: lỗi/timeout ở kiểm tra quyền/xác thực thì từ chối; không nuốt exception; lỗi giữa chừng không để trạng thái dở.
- [ ] Sự kiện bảo mật (đăng nhập sai, từ chối quyền, vượt hạn mức) được ghi log/audit, không chứa PII.
- [ ] Dependency/image mới có ADR và khóa phiên bản; không deserialize dữ liệu không tin cậy; event/message kiểm tra schema/nguồn.
- [ ] Thư viện có lỗ hổng đã biết; không bật tính năng debug/actuator mở ở môi trường thật.

## 3. Performance (15%)
- [ ] N+1 (JPA lazy trong vòng lặp): dùng `JOIN FETCH`/entity graph/truy vấn batch.
- [ ] List endpoint có phân trang + giới hạn; không trả toàn bộ bảng.
- [ ] Truy vấn lọc/sắp xếp có index phù hợp; tránh `SELECT *`, hàm bọc cột làm mất index, `LIKE '%x'`.
- [ ] Không gọi I/O/DB trong vòng lặp khi có thể batch; không giữ transaction/khóa trong lúc gọi dịch vụ ngoài.
- [ ] Tài nguyên: đóng connection/stream, pool đúng cỡ, timeout cho mọi cuộc gọi ngoài, cache có TTL và chiến lược vô hiệu hóa.
- [ ] Tối ưu có số đo (baseline → sau thay đổi), không tối ưu theo cảm giác.

## 4. Maintainability (15%)
- [ ] Tuân thủ convention của `CLAUDE.md` (cấu trúc package, đặt tên, DTO tách entity).
- [ ] Không trùng lặp (copy-paste khác biến); tái dùng util đã có thay vì viết lại.
- [ ] Hàm ≤ 3–4 tham số (không thì dùng đối tượng), lồng điều kiện ≤ 2–3 cấp, hàm/lớp một trách nhiệm.
- [ ] Không magic string/number: dùng enum/hằng.
- [ ] Không lộ ORM entity/phản hồi API ngoài ra ngoài ranh giới (leaky abstraction); không state dư thừa (field suy ra được).
- [ ] Over-engineering: pattern phức tạp cho việc đơn giản (YAGNI); code chết; TODO mồ côi.

## 5. Testability & Test (15%)
- [ ] Dependency được inject (constructor injection, không field injection, không `new` cứng, không static khó mock).
- [ ] Test phủ đúng đặc tả: đường chính, biên, mỗi mã lỗi, đồng thời, idempotency, phân quyền.
- [ ] **Test xanh vô nghĩa**: `assertTrue(true)`, không assert gì, assert giá trị không truy được về spec, mock mọi thứ đến mức không kiểm tra gì thật, thiếu `verify` tác dụng phụ/`never()`.
- [ ] Không `@Disabled`/hạ assertion để xanh; test độc lập, không phụ thuộc thứ tự/thời gian thật.

## 6. Kiến trúc
- [ ] Hướng phụ thuộc đi vào trong: `domain` không import framework/DB/HTTP; controller không chứa logic nghiệp vụ.
- [ ] Ranh giới module (module/package theo convention của project) không bị phá; không phụ thuộc vòng.
- [ ] Không God object (> ~300 dòng, nhiều trách nhiệm), interface quá to.
- [ ] Hợp đồng công khai (API, event schema) ổn định và có phiên bản; thay đổi phá vỡ có ghi rõ.

## 7. Dữ liệu & migration
- [ ] Migration đánh số, chạy lại được, không sửa migration đã áp dụng, có đường quay lại hoặc ghi rõ không thể.
- [ ] Ràng buộc DB (NOT NULL, FK, UNIQUE, CHECK) khớp quy tắc nghiệp vụ, không chỉ dựa vào code.
- [ ] Thao tác nặng trên bảng lớn (thêm cột có default, tạo index) không khóa bảng lâu.

## 8. Lỗi hay gặp theo ngôn ngữ
- **Java/Spring**: field injection thay constructor injection; `Optional.get()` không kiểm tra; `equals` không `hashCode`; `==` so sánh String/Integer; `@Transactional` trên private/self-call; `@Async` không cấu hình executor; mở stream/connection không đóng; `SimpleDateFormat` dùng chung giữa luồng; bắt `Exception`/`Throwable` quá rộng; N+1 JPA; `@Entity` lộ ra API; log bằng nối chuỗi.
- **SQL**: nối chuỗi; `SELECT *`; thiếu `LIMIT`/index; `= NULL` thay `IS NULL`; `NOT IN` với NULL; chuyển kiểu ngầm làm mất index.
- **TypeScript/Vue**: thiếu `await`; Promise reject không bắt; `==` thay `===`; `parseInt` không radix; watcher/listener/timer không dọn khi unmount; mutate prop; tin dữ liệu API không kiểm kiểu; XSS qua `v-html`.
- **Python**: tham số mặc định mutable; `except:` trần; `is` so sánh giá trị.

## Trọng số & mức độ
| Chiều | Trọng số |
|---|---|
| Correctness | 30% |
| Security | 25% |
| Performance | 15% |
| Maintainability | 15% |
| Testability | 15% |

| Mức | Ý nghĩa | Hành động |
|---|---|---|
| Blocker | Sai nghiệp vụ, mất/lệch tiền, lỗ hổng bảo mật, mất dữ liệu | Chặn merge, sửa ngay |
| Major | Lỗi đúng đắn/đồng thời/hiệu năng đáng kể, thiếu test phần quan trọng | Sửa trước khi xong feature |
| Minor | Nên sửa, có thể theo dõi | Ghi nhận |
| Nit | Gợi ý nhỏ | Tùy chọn |

## Lỗi AI hay mắc (soi kỹ)
1. Bẫy bảo mật: nối SQL, hardcode secret, thiếu kiểm tra quyền.
2. Null safety: chuỗi `.a().b().c()` không kiểm tra.
3. Đồng thời/async: thiếu `await`, race, transaction sai ranh giới.
4. Over-engineering: pattern thừa cho việc đơn giản.
5. Hallucination: gọi hàm/lớp/cấu hình không tồn tại hoặc của phiên bản cũ.
6. Test chỉ có happy path, assertion bịa giá trị không từ spec.
