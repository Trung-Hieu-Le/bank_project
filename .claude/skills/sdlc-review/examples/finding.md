# Ví dụ phát hiện review

## Tốt: cụ thể, kiểm chứng được, có kịch bản
| Mức | file:dòng | Chiều | Vấn đề | Kịch bản gây lỗi | Đề xuất |
|---|---|---|---|---|---|
| Blocker | `OrderService.java:88` | Correctness | Đọc tồn kho rồi trừ ở hai câu lệnh riêng, không khóa/không điều kiện | Hai request cùng đặt món cuối cùng: cả hai đọc `stock=1`, cả hai trừ → `stock=-1`, bán vượt tồn | `UPDATE ... SET stock = stock - :q WHERE id = :id AND stock >= :q` và kiểm tra số dòng cập nhật; thêm test đồng thời |

## Xấu: mơ hồ, không kiểm chứng
| Mức | file:dòng | Vấn đề |
|---|---|---|
| Major | (không có) | Code hơi phức tạp, nên refactor cho dễ đọc. |

Lỗi: không có vị trí, không có kịch bản, không có đề xuất cụ thể, là ý kiến thẩm mỹ.

## Ghi "cần xác minh" khi chưa chắc
| Mức | file:dòng | Vấn đề | Cần xác minh |
|---|---|---|---|
| Minor | `ReportJob.java:40` | Có thể N+1 nếu quan hệ `items` là lazy | Chưa mở entity để xác nhận kiểu fetch; kiểm tra `@OneToMany(fetch=...)` |
