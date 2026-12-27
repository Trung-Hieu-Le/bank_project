---
name: sdlc-doc-review
description: Soát tài liệu của một feature (yêu cầu, plan, BD, DD, test-spec) về đúng nguồn, đầy đủ, nhất quán nội bộ và liên tài liệu, lập ma trận truy vết. Dùng trước khi xin duyệt BD/DD, hoặc sau khi tài liệu được sửa.
argument-hint: <feature-slug> [requirements|plan|bd|dd|test|all]
---

# sdlc-doc-review

Chỉ đọc và báo cáo. Không sửa tài liệu; sửa là việc của bước tạo ra tài liệu đó, sau khi người dùng đồng ý.

## Đọc trước
`CLAUDE.md`, `.claude/rules/*.md`, `docs/glossary.md`, toàn bộ tài liệu của feature trong `docs/`, ADR liên quan.

## Cách chạy
1. **Giao cho subagent `doc-reviewer`** (context sạch, chỉ đọc) với danh sách file cần soát. Review trong cùng phiên vừa viết dễ bỏ sót lỗi của chính mình. Không có subagent thì tự làm và ghi rõ.
2. Phân tầng rủi ro khi soi: 🔴 số liệu, tên API/field/kiểu, mã lỗi, điều khoản, ràng buộc kỹ thuật (bắt buộc đối chiếu nguồn) · 🟡 logic nghiệp vụ, luồng xử lý (người có domain duyệt) · 🟢 văn phong, cấu trúc.
3. Kiểm 5 tầng nhất quán: thuật ngữ · format/ID · logic nội bộ · liên tài liệu (FR/NFR → BD → DD → test) · dữ liệu (field/kiểu/API/mã lỗi khớp giữa các file).
4. Chạy kiểu **adversarial**: đóng vai người đọc khó tính (QA trưởng, kiến trúc sư, security) tìm ≥ 5 điểm sai/thiếu/mâu thuẫn; mỗi điểm trích đoạn cụ thể.
5. Lập **ma trận truy vết** `Req ID | Mô tả | BD | DD | Test | Trạng thái (✅/⚠️/❌)`.
6. Khi tài liệu vừa được sửa: **diff-review**, đưa bản cũ và bản mới (qua `git diff`) để bắt lỗi "sửa chỗ này quên chỗ kia".

## Đầu ra
`docs/04-test/<slug>-doc-review.md`: ma trận truy vết, bảng phát hiện `Vị trí | Vấn đề | Mức | Đề xuất sửa` (kèm trích đoạn), mục "Không kiểm được". Cuối cùng liệt kê các điểm 🔴 cần **người** đối chiếu nguồn trước khi duyệt; AI review giảm lỗi chứ không thay cổng duyệt của người.

## Gate
Không còn 🔴 chưa xử lý thì mới đề nghị người dùng duyệt tài liệu. Mâu thuẫn về "giá trị/thuật ngữ nào là chuẩn" do người quyết, không tự chọn.

## Không được
Sửa tài liệu; chọn thay người dùng thuật ngữ/giá trị nào là chuẩn; bịa lỗi cho đủ số; bỏ qua điểm 🔴; xác nhận "đúng nguồn" khi không có nguồn để đối chiếu.

## Checklist trước khi báo xong
- [ ] Đã đọc đủ tài liệu liên quan (thiếu file thì nêu rõ phạm vi)
- [ ] Đủ 5 tầng nhất quán; ma trận truy vết đầy đủ
- [ ] Mỗi lỗi có trích đoạn của cả hai phía
- [ ] Danh sách 🔴 cho người đối chiếu nguồn; mục "Không kiểm được"
