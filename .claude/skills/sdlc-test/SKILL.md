---
name: sdlc-test
description: Thiết kế và viết test cho một feature từ BD/DD (unit, integration, contract, hiệu năng), chạy và báo kết quả thật. Dùng sau hoặc song song với sdlc-code.
argument-hint: <feature-slug>
---

# sdlc-test

## Đọc trước
- `CLAUDE.md` (công cụ test, ngưỡng coverage, lệnh), `.claude/rules/*.md`.
- `docs/01-bd/<slug>.md`, `docs/02-dd/<slug>.md` (mục "Kế hoạch test", validation, error code, giao dịch).

## Việc làm
1. Lập đặc tả test `docs/04-test/<slug>.md` theo `templates/test-spec.md`: ánh xạ yêu cầu/quy tắc/error code → test case (đường chính, biên, lỗi, đồng thời, idempotency, bảo mật theo `sdlc-review/references/security.md`: tối thiểu S01 truy cập chéo chủ, S05 input độc hại, S07 brute-force/token sai nếu có xác thực, S10 lỗi giữa chừng fail-closed).
2. Chọn tầng test phù hợp: unit cho logic thuần; integration với hạ tầng thật qua container (không mock DB/MQ khi mục tiêu là kiểm tra tích hợp); test ranh giới module/kiến trúc nếu project có; test hiệu năng/tải cho đường nóng nếu NFR yêu cầu.
3. Viết test theo convention: Arrange–Act–Assert, đặt tên `method_state_expectedBehavior`, mỗi test một hành vi. Phủ rõ: đường chính, null/rỗng, biên, lỗi của dependency, exception, mỗi mã lỗi. Test độc lập, lặp lại được, dữ liệu tự dọn, không phụ thuộc thứ tự. Một hàm/lớp mỗi lượt; mock theo **interface/signature thật** của dependency (đọc code, đừng đoán).
4. **Nguồn của giá trị kỳ vọng**: mỗi assertion phải truy được về yêu cầu/BD/DD (ghi ID ở cột test-spec hoặc comment). Giá trị không có nguồn → hỏi, không bịa.
5. Chạy test, báo kết quả thật (pass/fail/skip, coverage nếu có).
6. **Test fail**, phân loại trước khi sửa:
   - Lỗi compile → mock/gọi sai class/method: đối chiếu code thật.
   - Assertion sai: code production sai → sửa code (hoặc báo `sdlc-code`); assertion sai logic → giải thích và xin xác nhận trước khi sửa test.
   - Test xanh nhưng sai ý (không kiểm tra đúng thứ) → viết lại.
   Không hạ assertion, không `@Disabled`, không xóa test để xanh.
7. **Soi "xanh vô nghĩa"** trước khi báo xong: `assertTrue(true)`, không assert, assert giá trị bịa, mock mọi thứ đến mức không kiểm tra logic thật, thiếu `verify`/`never()` cho tác dụng phụ. Với test quan trọng, thử phá logic tạm thời (hoặc đổi kỳ vọng) để chắc test thật sự đỏ khi sai, rồi hoàn lại.
8. Dữ liệu giả cần giá trị trông như secret: dùng giá trị rõ ràng giả và comment `guard:allow-secret`.

## Đầu ra
Test code, `docs/04-test/<slug>.md`, kết quả chạy.

## Gate
Test case trong đặc tả đều có test tương ứng và pass; trường hợp nào chưa tự động hóa thì ghi rõ lý do.

## Không được
Hạ assertion, `@Disabled`, xóa test để xanh; bịa giá trị kỳ vọng; mock DB/broker khi mục tiêu là kiểm tra tích hợp; test phụ thuộc thứ tự hoặc dữ liệu thật; báo "pass" khi chưa chạy.

## Checklist trước khi báo xong
- [ ] Mỗi yêu cầu/mã lỗi/quy tắc có test; mỗi assertion có nguồn kỳ vọng
- [ ] Có đủ: đường chính, biên, lỗi, đồng thời, idempotency, phân quyền (nếu áp dụng)
- [ ] Đã soi "xanh vô nghĩa"; test độc lập, tự dọn dữ liệu
- [ ] Kết quả chạy thật ghi vào test-spec; phần chưa tự động hóa nêu lý do
