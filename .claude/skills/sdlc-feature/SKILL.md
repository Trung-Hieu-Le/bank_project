---
name: sdlc-feature
description: Workflow trọn một feature (brainstorm → plan → BD → DD → code → test → review), khai báo bước nào tuần tự/song song, dừng chờ người dùng duyệt ở mỗi gate, có checklist trước khi báo xong. Dùng khi muốn làm trọn một feature từ ý tưởng đến hoàn thành.
argument-hint: <feature-slug hoặc mô tả ngắn>
disable-model-invocation: true
---

# sdlc-feature (workflow)

Workflow lo **đúng quy trình** (thứ tự, gate, bước nào song song); từng skill `sdlc-*` lo **đúng chất lượng** của bước của nó; rule `.claude/rules/` là lớp bảo vệ bên ngoài, luôn có hiệu lực. Workflow này chỉ điều phối, không tự làm thay skill. Hỏi/xin duyệt bằng công cụ hỏi-đáp có lựa chọn (`AskUserQuestion`) khi có.

## Quy trình
| Bước | Skill | Chạy | Gate (dừng chờ người dùng) |
|---|---|---|---|
| 1 | `sdlc-brainstorm` | Tuần tự | Duyệt yêu cầu |
| 2 | `sdlc-plan` | Tuần tự (cần 1 Approved) | Duyệt plan + ADR |
| 3 | `sdlc-bd` → `sdlc-doc-review` | Tuần tự | Duyệt BD |
| 4 | `sdlc-dd` → `sdlc-doc-review` | Tuần tự (cần 3 Approved) | Duyệt DD |
| 5 | `sdlc-code` (từng task) + `sdlc-test` (test-spec) | **Song song được**: viết test-spec trong lúc code; code từng task một | Build + test xanh |
| 6 | `sdlc-review` ∥ `sdlc-doc-review` | **Song song** (hai subagent chỉ đọc độc lập) | Hết Blocker/Major và 🔴 |

Bước tuần tự phải chờ bước trước `Approved`. Chỉ song song những việc không phụ thuộc đầu ra của nhau; việc ghi file thì không để hai tác nhân cùng sửa một file. Ngoài luồng: `sdlc-bugfix` (sửa lỗi), `sdlc-debug`, `sdlc-prompt`.

## Cách chạy
1. Xác định `feature-slug` (kebab-case). Kiểm tra `docs/` xem feature đã đến bước nào (file + dòng `Trạng thái`), **tiếp tục từ bước dở**, không làm lại bước đã Approved.
2. Chạy từng bước theo SKILL.md của nó. Hết bước: tóm tắt ngắn (đã làm gì, file nào, quyết định cần người dùng), rồi **dừng** ở gate.
3. Chỉ chuyển bước khi người dùng duyệt rõ ràng. Không tự đổi `Draft` thành `Approved`.
4. Người dùng yêu cầu sửa → quay lại bước tương ứng, sửa tài liệu, xin duyệt lại; rà các bước sau phụ thuộc tài liệu đó (theo `system-integrity.md`).
5. Bước code lặp theo từng task nhỏ của plan (một task một lượt), không làm cả feature một lần.
6. Cuối feature: tổng kết (tài liệu, code, test, review), đề xuất commit message. Người dùng tự commit/push.

## Không được
Bỏ bước, gộp gate, code khi BD/DD chưa Approved, báo xong khi build/test chưa chạy, để hai bước song song sửa cùng một file.

## Checklist trước khi nói "Xong"
- [ ] Yêu cầu, plan, BD, DD đều `Approved` (do người dùng duyệt), ADR liên quan đã ghi
- [ ] Mọi FR/NFR có thiết kế và test (ma trận truy vết không còn ❌)
- [ ] `./mvnw ... verify` (hoặc lệnh trong `CLAUDE.md`) chạy xanh, có output thật
- [ ] `docs/04-test/<slug>-review.md` không còn Blocker/Major; `…-doc-review.md` không còn 🔴
- [ ] Không secret/dữ liệu thật trong code, test, tài liệu; `.env.example` đủ biến
- [ ] Tài liệu khớp code cuối cùng; đã đề xuất commit message
