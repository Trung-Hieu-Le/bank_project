---
name: sdlc-plan
description: Biến yêu cầu đã duyệt thành kế hoạch thực hiện (task, thứ tự, rủi ro, quyết định kiến trúc ADR). Dùng sau sdlc-brainstorm, trước thiết kế.
argument-hint: <feature-slug>
---

# sdlc-plan

## Đọc trước
- `CLAUDE.md`, `.claude/rules/*.md`.
- `docs/00-requirements/<feature-slug>.md` phải ở trạng thái `Approved`. Nếu chưa, dừng và báo.

## Việc làm
1. Chia công việc thành task nhỏ. Task tốt: **nhỏ** (≤ ~4 giờ, quá 1 ngày thì chia tiếp), **độc lập tương đối** (hoặc ghi rõ phụ thuộc), **kiểm chứng được** (tiêu chí hoàn thành cụ thể), **đủ thông tin** (đụng file/module nào). Mỗi task có: mục tiêu, file/module liên quan, đầu ra, phụ thuộc, cỡ (S/M/L), tiêu chí hoàn thành.
   - Chiến lược chia: theo rủi ro (phần chưa chắc kéo lên làm sớm, dạng spike) · theo luồng nghiệp vụ (vertical slice, demo được sớm) · theo phụ thuộc (nền tảng trước) · theo lớp kỹ thuật (chỉ khi CRUD đơn giản). Thường phối hợp.
   - Đừng quên task "ẩn": migration, cấu hình/biến môi trường, test, phân quyền, rollback, tài liệu, quan sát (log/metric).
2. Sắp xếp thứ tự và chỉ ra đường găng; tách phần có thể làm song song. Vẽ phụ thuộc bằng Mermaid.
3. Xác định thay đổi ảnh hưởng: module, API, DB (migration), cấu hình, hạ tầng, tài liệu.
4. Nhận diện quyết định kiến trúc cần ghi ADR (chọn công nghệ, thư viện mới, pattern). Mỗi quyết định một file ADR theo `templates/adr.md`, đánh số tăng dần trong `docs/03-adr/`.
5. Nêu rủi ro và cách giảm thiểu; điều chưa chắc cần người dùng quyết.
6. **Tự rà soát danh sách task**: có task sót? thứ tự phụ thuộc đúng chưa? task nào còn quá to/quá vụn? mỗi FR/NFR có task phủ chưa (điền cột truy vết)?
7. Ghi vào `docs/plan/<feature-slug>.md` theo `templates/plan.md`, `Trạng thái: Draft`.

## Đầu ra
`docs/plan/<feature-slug>.md`, các `docs/03-adr/NNNN-*.md` (Draft).

## Gate
Dừng chờ người dùng duyệt plan và ADR. Duyệt xong mới đổi sang `Approved` và đề xuất `sdlc-bd`.

## Không được
Lập plan khi yêu cầu chưa `Approved`; task > 1 ngày; chọn công nghệ mới mà không có ADR; bỏ sót task ẩn (migration, cấu hình, test, phân quyền, rollback, tài liệu).

## Checklist trước khi báo xong
- [ ] Mỗi task có file/module, phụ thuộc, cỡ ≤ ~4h, tiêu chí hoàn thành
- [ ] Mỗi FR/NFR có ít nhất một task phủ
- [ ] Đường găng và phụ thuộc đã vẽ (Mermaid); phần song song được đã chỉ ra
- [ ] Mỗi quyết định kiến trúc có ADR (Draft)
- [ ] Rủi ro và câu hỏi cần người dùng quyết đã nêu
