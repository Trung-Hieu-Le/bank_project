---
name: sdlc-bugfix
description: Workflow sửa lỗi (bug) gọn, không qua BD/DD: debug có bằng chứng → viết test tái hiện (đỏ) → sửa tối thiểu → test xanh → review. Dùng khi có bug đã biết hành vi mong đợi, không đổi API/DB/hành vi thiết kế.
argument-hint: <mô tả lỗi hoặc đường dẫn log>
---

# sdlc-bugfix (workflow)

Là ngoại lệ có kiểm soát của `workflow-gates.md`: được bỏ BD/DD **chỉ khi** việc sửa không đổi hành vi thiết kế, API, DB hay hợp đồng sự kiện. Nói rõ đây là ngoại lệ. Nếu cần đổi thiết kế → dừng, quay về `sdlc-feature`.

## Quy trình
| Bước | Skill | Chạy | Gate |
|---|---|---|---|
| 1. Tìm nguyên nhân | `sdlc-debug` (bước 1–5) | Tuần tự | Root cause có bằng chứng; **dừng hỏi** nếu cần đổi thiết kế |
| 2. Test tái hiện | `sdlc-test` | Tuần tự | Test **đỏ** đúng vì lỗi đó |
| 3. Sửa tối thiểu | `sdlc-code` (ngoại lệ không BD/DD) | Tuần tự | Test tái hiện xanh, bộ test liên quan xanh |
| 4. Review | `sdlc-review` (diff nhỏ) | Tuần tự | Hết Blocker/Major |
| 5. Phòng ngừa | `sdlc-debug` bước 7 | Tuần tự | Debug Summary ghi xong |

## Không được
- Sửa khi chưa có test tái hiện (trừ khi không thể tự động hóa: nói rõ lý do).
- Sửa kèm refactor hay "tiện tay" việc khác.
- Che triệu chứng (bắt exception rồi bỏ qua, nới điều kiện) khi chưa rõ root cause.
- Tự commit (đề xuất message `fix(scope): ...`).

## Checklist trước khi báo xong
- [ ] Root cause nêu được bằng bằng chứng, không phải giả thuyết
- [ ] Test tái hiện đã đỏ trước khi sửa và xanh sau khi sửa
- [ ] Diff chỉ gồm thay đổi cần cho lỗi
- [ ] Bộ test liên quan chạy xanh (kèm output thật)
- [ ] Tài liệu liên quan còn đúng; có Debug Summary

## Đầu ra
Code sửa, test tái hiện, `docs/04-test/debug-<slug>.md`, đề xuất commit message.
