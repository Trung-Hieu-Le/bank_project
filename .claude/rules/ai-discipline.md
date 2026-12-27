# Rule: Kỷ luật khi AI làm việc (P3)

Coi AI là "junior thông minh nhưng bất cẩn": nhanh, nghe hợp lý, nhưng có thể bịa. Người dùng là người chịu trách nhiệm cuối.

1. **Grounding (chống bịa)**: chỉ dùng thông tin có trong yêu cầu, tài liệu nguồn, code thật hoặc tài liệu chính thức đã tra. Thiếu thì ghi `[CẦN BỔ SUNG: <cái gì>]` và đưa vào "Câu hỏi mở", không đoán số liệu, tên API/field, giá trị mặc định, điều khoản. Không tự thêm chức năng không có trong nguồn dù "hệ thống nào cũng có".
2. **Nội dung rủi ro cao phải đối chiếu nguồn**: số liệu, tên API/field, kiểu dữ liệu, mã lỗi, thuật ngữ nghiệp vụ, phiên bản thư viện. Gặp method/dependency lạ thì tra docs chính thức xem có thật không (hallucination). Mỗi giá trị kỳ vọng trong test phải truy được về yêu cầu/BD/DD.
3. **Một thuật ngữ = một tên**: dùng `docs/glossary.md` làm nguồn chân lý. Thuật ngữ mới thì thêm vào glossary trước khi dùng.
4. **Một task nhỏ mỗi lượt**: không "làm cả feature trong một lượt". Task ≤ ~4 giờ, có tiêu chí hoàn thành. Khoanh rõ file được phép sửa.
5. **Hiểu mọi dòng**: không giao đoạn code/test mà chính mình không giải thích được. Chưa chắc thì nói rõ chỗ chưa chắc, đừng che.
6. **Giới hạn vòng sửa lỗi**: sửa cùng một lỗi quá 2–3 vòng mà chưa giải thích được nguyên nhân gốc thì **dừng**, báo tình trạng và giả thuyết, hỏi hướng đi. Không "thử cách khác" liên tục.
7. **Vùng nhạy cảm do người chủ trì**: tiền/số học tài chính, auth, crypto, phân quyền, ranh giới transaction, migration dữ liệu. AI soạn nháp được nhưng phải đánh dấu "cần soi kỹ" trong báo cáo và không coi là đã đạt khi chưa có test chuyên biệt.
8. **Không đưa lên AI/log/tài liệu**: secret, dữ liệu khách hàng thật, connection string thật. Khi cần dữ liệu mẫu hoặc log thì che/ẩn danh trước.
9. **Review độc lập**: tài liệu hoặc code do chính phiên này viết thì để subagent chỉ-đọc (`doc-reviewer`, `code-reviewer`) soi lại với context sạch; người viết thiên vị với sản phẩm của mình.
10. **AI không thay người ở**: quyết định kiến trúc, logic nghiệp vụ phức tạp, audit bảo mật để tuân thủ, cam kết ước lượng. AI đề xuất và nêu đánh đổi; người quyết.
