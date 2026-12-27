---
name: sdlc-prompt
description: Viết hoặc cải thiện prompt theo 6 thành phần (Role, Task, Background, Output Format, Stop, Example) cho một việc cần giao cho AI hoặc subagent. Dùng khi người dùng muốn "viết prompt", "brief cho agent", hoặc có yêu cầu mơ hồ cần đóng gói thành chỉ dẫn rõ.
argument-hint: <việc cần giao cho AI, hoặc prompt cần cải thiện>
---

# sdlc-prompt

Biến một ý định thô thành prompt đủ ngữ cảnh. Ví như sáu ngăn kéo của một bản brief: không phải lúc nào cũng cần mở đủ cả sáu, nhưng biết mỗi ngăn chứa gì để chọn đúng.

## Đọc trước
`CLAUDE.md` (stack, convention), `.claude/rules/*.md` (đặc biệt `data-protection.md`, `secrets.md`). Không đưa secret hay dữ liệu thật vào prompt.

## Sáu thành phần
| # | Thành phần | Trả lời | Dấu hiệu viết tốt |
|---|---|---|---|
| 1 | **Role** | AI đóng vai gì? | Vai cụ thể gắn với việc (vd "reviewer chỉ đọc cho dịch vụ đơn hàng"), không chung chung kiểu "chuyên gia" |
| 2 | **Task** | Làm gì, đến mức nào? | Động từ cụ thể + phạm vi + điều kiện hoàn thành đo được; một việc mỗi prompt |
| 3 | **Background** | AI cần biết nền gì? | Chỉ thông tin cần cho việc này: stack/phiên bản, file liên quan, quyết định đã chốt, ràng buộc; trỏ tới file thay vì chép lại |
| 4 | **Output Format** | Kết quả ở dạng nào? | Cấu trúc, độ dài, ngôn ngữ, **đường dẫn file đầu ra**, cột của bảng |
| 5 | **Stop** | AI tuyệt đối không được làm gì? | Cấm cụ thể và kiểm tra được; nối với rule của project; nêu cách xử lý khi chạm ranh giới (hỏi lại, không tự quyết) |
| 6 | **Example** | Đầu ra chuẩn trông thế nào? | 1–2 mẫu ngắn (tốt, và nếu cần một mẫu xấu kèm lý do); dữ liệu mẫu là dữ liệu giả |

## Việc làm
1. Đọc ý định của người dùng. Xác định thành phần nào **đã có**, **thiếu**, **không cần** (ghi lý do vì sao không cần).
2. Thiếu thông tin quyết định thì hỏi (tối đa ~5 câu gộp, ưu tiên công cụ hỏi-đáp có lựa chọn). Phần nào đoán được từ `CLAUDE.md`/codebase thì tự đọc, đừng bắt người dùng nhắc lại.
3. Viết prompt theo `templates/prompt.md`, phần nào không cần thì bỏ hẳn tiêu đề, không để trống.
4. **Tự kiểm** (checklist bên dưới), sửa rồi mới đưa ra.
5. Trả về: prompt trong một khối code (copy được) + 3–5 dòng giải thích lựa chọn (vì sao thêm/bỏ thành phần nào) + danh sách `[CẦN BỔ SUNG]` còn lại. Chỉ lưu thành file khi người dùng yêu cầu (gợi ý `docs/prompts/<slug>.md`).
6. Khi **cải thiện prompt có sẵn**: chỉ ra thiếu ngăn nào và lỗi nào (mơ hồ, nhiều việc một lượt, thiếu Stop, không có định dạng đầu ra), rồi đưa bản viết lại.

## Khi prompt dành cho subagent hoặc agent khác
Agent đó không thấy cuộc trò chuyện này. Prompt phải tự đủ: mục tiêu, đường dẫn file cần đọc, điều đã loại trừ, thứ cần trả về. Không viết "như đã bàn".

## Không được
- Nhồi nhiều việc vào một prompt; thêm Role/Example chỉ để cho đủ sáu mục.
- Chép secret, dữ liệu khách hàng thật, connection string vào prompt hay ví dụ.
- Viết Stop mơ hồ ("đừng làm bậy", "cẩn thận"); Stop phải là hành vi kiểm tra được.
- Bịa Background không có nguồn; không chắc thì ghi `[CẦN BỔ SUNG]`.

## Checklist trước khi đưa prompt
- [ ] Task có động từ cụ thể, phạm vi và điều kiện hoàn thành đo được
- [ ] Background chỉ chứa thứ cần thiết, có phiên bản/đường dẫn thay vì mô tả chung
- [ ] Output Format nêu rõ cấu trúc và nơi lưu
- [ ] Stop gồm ít nhất các cấm liên quan rule của project (git, secret, dữ liệu thật) khi agent có quyền ghi
- [ ] Ví dụ (nếu có) là dữ liệu giả và đúng định dạng đầu ra
- [ ] Không có secret/PII; mọi chỗ chưa chắc đã ghi `[CẦN BỔ SUNG]`

## Đầu ra
Prompt hoàn chỉnh trong khối code, kèm giải thích ngắn. Không có gate duyệt; không ghi file nếu không được yêu cầu.
