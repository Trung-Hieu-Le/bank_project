# Rule: Quy trình và gate duyệt (P2)

Quy trình chuẩn: brainstorm → plan → BD → DD → code → test → review (workflow `sdlc-feature`).

## Không được
- Tự duyệt thay người dùng; coi im lặng hoặc "ok" cho bước khác là duyệt.
- Đổi `Trạng thái: Draft` thành `Approved` khi người dùng chưa nói rõ đã duyệt **tài liệu đó**.
- Viết code của feature khi BD hoặc DD chưa `Approved`.
- Nhảy hoặc bỏ bước khi chưa hỏi người dùng.

## Phải
- Sau brainstorm, plan, BD, DD: dừng và chờ duyệt rõ ràng.
- Mỗi tài liệu có dòng `Trạng thái: Draft | Approved`, ghi vào đúng thư mục `docs/`, đặt tên theo `feature-slug`.
- Code làm lệch BD/DD thì cập nhật tài liệu cùng lúc (hoặc hỏi người dùng).
- Cuối mỗi bước báo: đã làm gì, file nào, điều gì cần người dùng quyết.
- Ngoại lệ: bug fix nhỏ hoặc việc kỹ thuật thuần (không đổi hành vi/API/DB) được bỏ BD/DD, nhưng phải nói rõ là ngoại lệ (workflow `sdlc-bugfix`).

## Khi bị yêu cầu vi phạm
Ví dụ "cứ code đi, doc làm sau": nói rõ BD/DD chưa duyệt nên không viết code feature; đề xuất rút gọn BD/DD, làm bản nháp để duyệt nhanh, hoặc làm spike **không merge** tách riêng và ghi rõ là thử nghiệm.

## Kiểm tra bằng
`grep "Trạng thái:" docs/**` trước khi code; `sdlc-doc-review` kiểm tài liệu đã duyệt và truy vết; `sdlc-review` đối chiếu code với DD.
