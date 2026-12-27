# perf

Đo tải đường nóng `POST /transfers` bằng JMeter 5.6.3 (ADR-0015). NFR-04: p95 < 200 ms ở 100 TPS.
Chỉ chạy trên máy dev, với môi trường cục bộ. Số đo chỉ có giá trị tương đối.

## Cách chạy
1. Hạ tầng + app cục bộ: `docker compose --env-file .env -f deploy/compose/docker-compose.yml --profile app up -d`
   (profile `app` đã gồm Kafka).
2. Seed dữ liệu giả (DB riêng cho perf): `PERF_PASSWORD=<mật khẩu> DB_PASSWORD=<mật khẩu DB> sh perf/seed.sh`
   → 700 người dùng, mỗi người một tài khoản, ghi `perf/data/users.csv` (700 người dùng để 6000 lệnh/phút
   ≈ 8,6 lệnh/phút/người, dưới rate limit 10/phút; mặc định `tpm=9` → 700 × 9 = 6300/phút ≈ 105 TPS).
3. Chạy: `PERF_PASSWORD=<mật khẩu> sh perf/run.sh` → báo cáo HTML ở `perf/results/<thời điểm>/report/`.
   Tham số: `-Jthreads`, `-Jrampup`, `-Jduration`, `-Jtpm` (mẫu/phút/thread, mặc định 9) (thêm vào cuối lệnh jmeter trong `run.sh`).

Mật khẩu lấy từ biến môi trường, không có trong repo. `perf/data/` và `perf/results/` nằm trong `.gitignore`.

## Liên ngân hàng: NFR-05 (`interbank_nfr05.py`)
Đo p50/p95/p99 của `POST /interbank/transfers` qua nginx với đối tác ở `SUCCESS`, `DELAY`, `NO_REPLY`. Chỉ cần Python 3 (thư viện chuẩn), không cần JMeter hay `seed.sh`.

1. Chạy đủ stack và đợi mọi service healthy (gateway lên sau cùng):
   `docker compose --env-file <file env> -f deploy/compose/docker-compose.yml --profile app --profile interbank up -d --build`
   (file env có `INTERBANK_ENABLED=true` và hai khóa `INTERBANK_*_HMAC_KEY`; cần build jar trước bằng `verify`).
2. `PERF_PASSWORD=<mật khẩu> python3 -I perf/interbank_nfr05.py`
   Tham số: `--base` (mặc định `http://127.0.0.1:18081/api`; cổng compose mặc định là 8081), `--sim` (mặc định `http://127.0.0.1:18083`; compose mặc định 8083), `--users 100`, `--requests 600`, `--concurrency 10`, `--scenarios`.
3. Kết quả in ra và lưu ở `perf/results/<thời điểm>/interbank-nfr05.json`. Đợi hết lệnh `PENDING`, rồi kiểm bất biến tiền:
   `docker compose ... exec -T postgres psql -U <user> -d <db> < perf/interbank_check.sql`

Mỗi lần chạy tạo người dùng giả mới, nên chỉ dùng DB bỏ đi được. Giữ `--requests / --users` ≤ 9 để không vượt rate limit 10 lệnh/phút/người. Số đo gần nhất: [docs/04-test/interbank-transfer.md](../docs/04-test/interbank-transfer.md) §3.

## Ghi kết quả (điền sau khi chạy)
Ghi cấu hình máy (CPU, RAM, Docker), TPS đạt, p95/p99, tỉ lệ lỗi, và việc đối chiếu sổ cái sau đo
(`transfer_balance_mismatch_total` = 0). Chưa có số đo: chưa chạy.

Lưu ý khi đọc kết quả: chỉ tính p95/TPS trên label `POST /transfers` (loại mẫu `POST /auth/login`, bcrypt, chạy một lần mỗi thread); ramp-up 60 s nằm trong 180 s nên chỉ ~120 s là ổn định. Access token sống 900 s, nên `-Jduration` > 900 sẽ gặp 401.
