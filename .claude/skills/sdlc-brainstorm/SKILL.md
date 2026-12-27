---
name: sdlc-brainstorm
description: Làm rõ yêu cầu một feature/ý tưởng, đề xuất phương án và đánh đổi, ghi thành tài liệu yêu cầu để duyệt. Dùng trước khi lên plan hoặc thiết kế.
argument-hint: <feature-slug hoặc mô tả ngắn>
---

# sdlc-brainstorm

## Đọc trước
- `CLAUDE.md` (mục tiêu, stack, quy tắc miền) và `.claude/rules/*.md`.
- Tài liệu liên quan đã có trong `docs/`.

## Đầu vào
Ý tưởng/feature do người dùng nêu (`$ARGUMENTS`).

Nên có đủ 4 thành phần (thiếu thì hỏi, vì AI sẽ đoán theo "dự án trung bình trên Internet"): **Context** (dự án, stack, quy mô) · **Requirement** (cần gì, đầu vào) · **Output** mong muốn · **Constraint** (hạn, tài nguyên, thứ không được đụng).

## Việc làm
1. Đọc codebase/tài liệu hiện có trước (tự đọc, đừng bắt người dùng mô tả lại). Tóm tắt lại yêu cầu bằng lời của bạn, liệt kê **giả định**; điều không có trong nguồn thì ghi `[CẦN BỔ SUNG]`, không bịa.
2. **Hỏi làm rõ trước khi đề xuất** (bước quan trọng nhất, hay bị bỏ qua): tối đa ~5 câu đã gộp, dùng công cụ hỏi-đáp có lựa chọn (`AskUserQuestion`) khi có thể. Thiếu thông tin chặn việc đề xuất thì dừng và hỏi.
3. Xác định: mục tiêu, người dùng/actor, phạm vi (in/out of scope), ràng buộc (kỹ thuật, bảo mật, hiệu năng, tuân thủ), tiêu chí thành công đo được.
4. Đưa **2–3 phương án** với ưu/nhược/rủi ro, nêu phương án khuyến nghị và lý do. Có nhận định thì nói, không liệt kê dàn trải.
5. **Phản biện** phương án khuyến nghị: "What could go wrong?" (điểm yếu, giả định dễ sai, thứ AI không biết về nghiệp vụ/team). Liệt kê rủi ro, câu hỏi mở, phụ thuộc.
6. **Đúng độ cao**: dừng ở mức "làm hướng nào, vì sao". Không liệt kê task chi tiết (việc của `sdlc-plan`), tránh neo người dùng vào hướng chưa được so sánh.
7. Ghi vào `docs/00-requirements/<feature-slug>.md` theo `templates/requirements.md`, `Trạng thái: Draft`.

## Đầu ra
`docs/00-requirements/<feature-slug>.md`.

## Gate
Dừng. Chỉ khi người dùng duyệt thì đổi `Trạng thái: Approved` và đề xuất chạy `sdlc-plan`.

## Không được
Đề xuất khi còn thiếu thông tin chặn; liệt kê task chi tiết (việc của plan); tự đổi `Approved`; chọn thay người dùng khi các phương án đánh đổi khác nhau về nghiệp vụ.

## Checklist trước khi báo xong
- [ ] Đã hỏi làm rõ trước khi đề xuất; giả định đã liệt kê
- [ ] Có in/out of scope và tiêu chí thành công đo được
- [ ] 2–3 phương án có ưu/nhược/rủi ro, có khuyến nghị kèm lý do và phản biện
- [ ] Câu hỏi mở được đánh số để người dùng trả lời
- [ ] Không còn nội dung bịa; chỗ thiếu ghi `[CẦN BỔ SUNG]`
