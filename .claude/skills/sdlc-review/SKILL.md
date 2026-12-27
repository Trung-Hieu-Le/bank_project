---
name: sdlc-review
description: Review thay đổi code của một feature theo 5 chiều (correctness, security, performance, maintainability, testability), có checklist chi tiết, ưu tiên chạy bằng subagent độc lập, báo phát hiện theo mức độ. Dùng sau sdlc-code/sdlc-test.
argument-hint: <feature-slug>
---

# sdlc-review

Review chỉ đọc và báo cáo. **Không tự sửa code**; sửa là việc của `sdlc-code` sau khi người dùng đồng ý. Tài liệu thì dùng `sdlc-doc-review`.

## Đọc trước
- `CLAUDE.md`, `.claude/rules/*.md` (đặc biệt `ai-discipline.md`), BD/DD/test-spec của feature.
- Thay đổi hiện tại: `git status`, `git diff` (chỉ lệnh đọc).
- `references/checklists.md`: checklist chi tiết, trọng số, mức độ, lỗi AI hay mắc.
- `examples/finding.md`: mẫu phát hiện tốt và xấu.

## Cách chạy
1. **Ưu tiên giao cho subagent `code-reviewer`** (context sạch, chỉ đọc) kèm: slug, đường dẫn BD/DD/test-spec, phạm vi diff. Người viết code tự review thường thiên vị. Không có subagent thì tự làm nhưng ghi rõ "review cùng phiên với người viết".
2. Review theo 5 chiều, trọng số: Correctness 30% · Security 25% · Performance 15% · Maintainability 15% · Testability 15%. Đi qua từng mục của `references/checklists.md`; chiều Security đi theo `references/security.md` (S01–S10), mỗi finding bảo mật ghi mã nhóm (vd `S01`). Bỏ mục không áp dụng và nói rõ lý do.
3. Đặc biệt soi: đúng DD/BD (API, validation, mã lỗi, DDL), secret/dữ liệu nhạy cảm, ranh giới transaction và đồng thời, idempotency, số học tiền, SQL/index/N+1, test xanh vô nghĩa, API nghi hallucination, vùng nhạy cảm đã đánh dấu trong `ai-discipline.md` mục 7.
4. Kiểm chứng từng phát hiện bằng cách đọc code liên quan trước khi báo. Không chắc → ghi "cần xác minh".
5. Tự phản biện lần cuối: "Có phát hiện nào là báo nhầm? Có vùng nào tôi chưa nhìn?".

## Đầu ra
Báo cáo `docs/04-test/<slug>-review.md`:
- Tóm tắt: điểm theo 5 chiều (nhận xét ngắn, không cần điểm số giả chính xác), kết luận có/không được coi là xong.
- Bảng phát hiện: `Mức (Blocker/Major/Minor/Nit) | file:dòng | Chiều | Vấn đề | Kịch bản gây lỗi cụ thể | Đề xuất sửa`.
- Mục "Không kiểm được" (và vì sao). Không có phát hiện thì nói thẳng, đừng bịa cho đủ.

## Gate
Không còn Blocker/Major chưa xử lý thì feature mới được coi là xong. Sau khi sửa, chạy lại review phần bị ảnh hưởng. Đề xuất commit message cho người dùng tự commit.

## Không được
Sửa code; báo phát hiện chưa kiểm chứng như đã chắc chắn; bàn format/style đã có công cụ; bịa phát hiện cho đủ số; bỏ qua vùng nhạy cảm vì "test xanh rồi".

## Checklist trước khi báo xong
- [ ] Đã đi qua đủ 5 chiều và các mục áp dụng của `references/checklists.md`
- [ ] Mỗi phát hiện có `file:dòng`, kịch bản gây lỗi cụ thể, mức độ, đề xuất
- [ ] Đã nêu những gì không kiểm được; đã tự phản biện báo nhầm
- [ ] Báo cáo ghi vào `docs/04-test/<slug>-review.md`
