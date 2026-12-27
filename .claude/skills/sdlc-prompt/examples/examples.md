# Ví dụ

## 1. Từ yêu cầu mơ hồ sang prompt tốt

**Yêu cầu thô (xấu):** "Viết test cho service đặt hàng."
Lỗi: không nói test loại nào, phủ gì, lưu đâu, được/không được đụng gì; AI sẽ đoán và thường chỉ viết happy path.

**Prompt sau khi viết lại:**
```
## Role
Bạn là kỹ sư test Java, viết test cho một service nghiệp vụ.

## Task
Viết unit test cho `OrderService.place` trong <module>. Hoàn thành khi mỗi mã lỗi trong docs/02-dd/<feature-slug>.md §4 có ít nhất một test và `./mvnw -f backend/pom.xml test` xanh.

## Background
- Stack và convention: xem CLAUDE.md. Mock theo interface thật của `ProductRepository`, `PaymentPort` (đọc code, đừng đoán).
- Quy tắc nghiệp vụ và mã lỗi: docs/02-dd/<feature-slug>.md.

## Output Format
- JUnit 5 + Mockito, Arrange–Act–Assert, tên `method_state_expected`.
- Mỗi test ghi comment nguồn kỳ vọng (mục DD).
- Báo kết quả chạy thật (pass/fail/skip).

## Stop
- Không sửa code production; test đỏ vì code sai thì báo, không nới assertion.
- Không bịa giá trị kỳ vọng không có trong DD; thiếu thì ghi [CẦN BỔ SUNG].
- Không dùng dữ liệu khách hàng thật; dùng dữ liệu giả.
- Không commit.
```

## 2. Brief cho subagent (phải tự đủ ngữ cảnh)

```
## Role
Reviewer độc lập, chỉ đọc.

## Task
Soát docs/01-bd/<feature-slug>.md và docs/02-dd/<feature-slug>.md: tìm chỗ tên field, kiểu dữ liệu, mã lỗi không khớp giữa hai file, và yêu cầu FR-01..FR-nn chưa có thiết kế.

## Background
Yêu cầu: docs/00-requirements/<feature-slug>.md. Thuật ngữ chuẩn: docs/glossary.md. Bạn không thấy cuộc trò chuyện trước, mọi thứ cần đọc nằm trong các file này.

## Output Format
Bảng `Vị trí | Vấn đề | Mức | Đề xuất`, mỗi lỗi trích đoạn của cả hai file. Kết thúc bằng mục "Không kiểm được".

## Stop
Không sửa file nào. Không bịa lỗi cho đủ số; không có lỗi thì ghi "đạt".
```

## 3. Khi nào bỏ bớt thành phần
- Việc một dòng, rõ ràng ("đổi tên biến X thành Y trong file Z"): chỉ cần Task.
- Không cần Example khi định dạng đầu ra đã là bảng nêu rõ cột.
- Không cần Role khi vai trò hiển nhiên từ Task.
Stop thì **giữ** mỗi khi agent có quyền ghi file hoặc chạy lệnh.
