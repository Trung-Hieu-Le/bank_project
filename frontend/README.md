# frontend
Vue 3 + Vite + TypeScript + Pinia + Vue Router + Tailwind. Mô phỏng internet banking để nhìn trực quan.

Đã có: đăng ký, đăng nhập, Tổng quan, mở tài khoản, chuyển tiền nội bộ và liên ngân hàng (tra tên người nhận, xem lại, OTP, theo dõi lệnh đang xử lý), chi tiết lệnh liên ngân hàng, lịch sử giao dịch, thông báo biến động số dư (chuông + badge ở thanh trên).

## Quy ước giao diện
- `features/<feature>/views/`: gọi API, giữ state và logic. `features/<feature>/components/`: chỉ hiển thị, nhận props và emit sự kiện.
- Màu, font: token trong `src/style.css` (`@theme`), theo `docs/stitch_modern_banking_web_forum/vnd_bank_design_system.md`. Không viết mã màu trực tiếp trong component.
- Kiểu lặp lại dùng lớp chung trong `src/style.css` (`card`, `btn`, `input`, `alert-error`...). Icon dùng `shared/ui/AppIcon.vue`.
- Một component cho mọi kích thước, chỉnh bằng breakpoint. Không nạp font, icon, CSS từ CDN.

Chạy ở thư mục gốc dự án (trong Docker, xem ADR-0010):

```sh
scripts/npm.sh ci
scripts/npm.sh run build          # vue-tsc + vite build
scripts/npm.sh run test           # Vitest (ADR-0016)
scripts/npm.sh run dev -- --host
```

Chạy cả ứng dụng (giao diện ở http://localhost:8081): xem [README gốc](../README.md).
