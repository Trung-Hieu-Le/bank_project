---
name: sdlc-debug
description: Debug lỗi hoặc điều tra hiệu năng theo quy trình có bằng chứng (reproduce, observe, isolate, hypothesize, verify, fix, prevent), an toàn với môi trường thật, ghi Debug Summary. Dùng khi có bug, test đỏ không rõ nguyên nhân, hoặc hệ thống chậm.
argument-hint: <mô tả lỗi hoặc đường dẫn log>
---

# sdlc-debug

AI là "pair debugger": đề xuất giả thuyết và cách kiểm chứng; mọi giả thuyết phải được kiểm chứng trước khi sửa.

## Đọc trước
`CLAUDE.md`, `.claude/rules/*.md`. Log/dữ liệu người dùng đưa vào phải **che** secret và PII trước khi dùng hoặc trích vào tài liệu.

## Quy trình
1. **Reproduce**: xác định môi trường (local/dev/staging/prod), thao tác, tần suất, mốc bắt đầu, thay đổi gần đây (code/config/DB/dependency/hạ tầng/dữ liệu). Thiếu thông tin thì hỏi. Chưa tái hiện được thì nói rõ, đừng đoán.
2. **Observe**: đọc log đầy đủ quanh sự cố (không chỉ dòng cuối). Tìm **root cause** (thường là `Caused by` sâu nhất / lỗi đầu tiên theo thời gian), phân biệt noise và nguyên nhân; dùng `correlationId` để lần theo request.
3. **Isolate**: lỗi ở lớp nào (UI/API/DB/hạ tầng/dịch vụ ngoài), do code/config/data/môi trường; thu gọn về đầu vào nhỏ nhất gây lỗi.
4. **Hypothesize**: 3–5 giả thuyết, mỗi cái ghi mức chắc chắn và bằng chứng. Phân biệt **đã xác nhận** với **giả thuyết**.
5. **Verify**: với mỗi giả thuyết nêu lệnh/test cụ thể để xác nhận hoặc loại. Kiểm từng giả thuyết một, không sửa nhiều thứ cùng lúc. Cách kiểm chứng ưu tiên: viết test tái hiện lỗi (đỏ) trước khi sửa.
6. **Fix**: sửa tối thiểu, đúng root cause chứ không che triệu chứng; đánh giá rủi ro hồi quy; có kế hoạch quay lại nếu đụng DB/cấu hình/hạ tầng. Test tái hiện chuyển xanh, chạy lại bộ test liên quan. Lỗi ảnh hưởng hành vi/API/DB thì cập nhật BD/DD.
7. **Prevent**: thêm test, log/metric còn thiếu, cập nhật tài liệu/runbook.

Dừng khi vòng sửa quá 2–3 lần mà chưa giải thích được nguyên nhân (`ai-discipline.md` mục 6).

## Tối ưu hiệu năng
Đo trước (baseline, cách đo, công cụ như `EXPLAIN ANALYZE`, profiler, JMeter), nêu giả thuyết nút thắt, đổi một thứ, đo lại, ghi đánh đổi và cách quay lại. Không tối ưu theo cảm giác.

## An toàn môi trường
- Ưu tiên lệnh **chỉ đọc** (xem log, `EXPLAIN`, `docker logs --tail`, thống kê). Lệnh có tác động (restart, clear cache, migrate, `UPDATE/DELETE`, `docker compose down`, đổi quyền) chỉ chạy khi hiểu tác động, có phê duyệt và kế hoạch quay lại.
- Môi trường thật: không sửa trực tiếp, không đưa dữ liệu thật hoặc secret vào tài liệu.
- Kiểm tra môi trường/phiên bản trước khi chạy lệnh AI gợi ý.

## Checklist trước khi áp dụng một fix
- [ ] Có bằng chứng cụ thể từ log/code, phân biệt chắc chắn vs giả thuyết
- [ ] Giải quyết root cause, không chỉ che triệu chứng
- [ ] Hợp stack/phiên bản/convention của project
- [ ] Có đụng config/DB/hạ tầng/dữ liệu không, có migration không
- [ ] Rủi ro hồi quy phần khác; có test hoặc lệnh để xác nhận sau fix

## Đầu ra
`docs/04-test/debug-<slug>.md` (Debug Summary): vấn đề · cách tái hiện · bằng chứng (đã che) · root cause · cách sửa · cách kiểm chứng · cách phòng ngừa · (nếu có) Optimization Summary: baseline → thay đổi → kết quả → đánh đổi → rollback.
Tóm tắt thay đổi code và **đề xuất** commit message; không tự commit.

## Không được
Sửa khi chưa có giả thuyết được kiểm chứng; sửa nhiều thứ cùng lúc; chạy lệnh có tác động trên môi trường thật khi chưa được duyệt; dán log/dữ liệu chưa che; chạy sửa quá 2–3 vòng không rõ nguyên nhân.
