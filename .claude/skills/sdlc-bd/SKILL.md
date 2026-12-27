---
name: sdlc-bd
description: Viết Basic Design (BD, thiết kế cơ bản) cho một feature: use case, danh sách API, ER, sequence, state, luồng lỗi. Dùng sau khi plan được duyệt.
argument-hint: <feature-slug>
---

# sdlc-bd (Basic Design)

## Đọc trước
- `CLAUDE.md`, `.claude/rules/*.md`.
- `docs/00-requirements/<slug>.md` và `docs/plan/<slug>.md` phải `Approved`; các ADR liên quan.
- BD của các feature liên quan để giữ nhất quán.

## Việc làm
1. Mô tả bối cảnh hệ thống và ranh giới (context diagram).
2. Use case / luồng nghiệp vụ chính và ngoại lệ.
3. Danh sách API/giao diện (tên, mục đích, actor), chưa đi vào chi tiết field.
4. Mô hình dữ liệu mức khái niệm/logic: ER (Mermaid), quy tắc toàn vẹn, dữ liệu nhạy cảm.
5. Sequence diagram (Mermaid) cho luồng chính và luồng lỗi/timeout; state diagram cho đối tượng có vòng đời.
6. **Threat model** (mục 8.1 của BD, theo `sdlc-review/references/security.md`): tài sản cần bảo vệ, kẻ tấn công, đường tấn công, biện pháp, rủi ro còn lại; áp dụng cho API công khai và luồng ghi tiền/dữ liệu nhạy cảm.
   Phi chức năng: bảo mật (authN/authZ), nhất quán/giao dịch, idempotency, hiệu năng, logging/audit, monitoring.
7. Truy vết: bảng ánh xạ yêu cầu (FR/NFR) → thành phần thiết kế.
8. Ghi vào `docs/01-bd/<slug>.md` theo `templates/bd.md`, `Trạng thái: Draft`. Chỉ dùng thông tin có trong yêu cầu/plan/ADR; thiếu thì ghi `[CẦN BỔ SUNG]` và đưa vào "Câu hỏi mở", đừng tự bịa. Không tự thêm chức năng ngoài yêu cầu; nếu thấy cần, ghi vào "Điểm cần xác nhận".
9. Dùng đúng thuật ngữ trong `docs/glossary.md`; thuật ngữ mới thì thêm vào glossary.
10. Tự kiểm tra rồi chạy `sdlc-doc-review` (subagent `doc-reviewer`) trước khi xin duyệt.

## Đầu ra
`docs/01-bd/<slug>.md`.

## Gate
Dừng chờ duyệt. Duyệt xong mới đổi `Approved` và đề xuất `sdlc-dd`.

## Không được
Viết khi yêu cầu/plan chưa `Approved`; thêm chức năng ngoài yêu cầu; đi vào chi tiết field/DDL (việc của DD); bịa số liệu hay tên không có nguồn.

## Checklist trước khi báo xong
- [ ] Mỗi FR/NFR có thành phần thiết kế (ma trận truy vết đầy đủ)
- [ ] Có luồng chính, luồng lỗi/timeout, state diagram cho đối tượng có vòng đời
- [ ] Có Threat model (S01–S10 đã duyệt từng nhóm, nhóm không áp dụng ghi lý do); bảo mật, giao dịch, idempotency, audit, dữ liệu nhạy cảm đã nêu
- [ ] Thuật ngữ khớp glossary; "Điểm cần xác nhận" và "Câu hỏi mở" đã liệt kê
- [ ] `sdlc-doc-review` đã chạy, không còn 🔴
