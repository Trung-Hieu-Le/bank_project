# compose
`docker-compose.yml`: PostgreSQL, Redis, Kafka (KRaft, ADR-0014) hai dịch vụ ứng dụng `bank-core`, `frontend` và hai dịch vụ liên ngân hàng `interbank-gateway`, `napas-simulator`. Biến lấy từ `.env` (mẫu: `.env.example`). Cổng chỉ mở trên `127.0.0.1`.

Chạy ở thư mục gốc dự án (`bank_project/`):

| Mục đích | Lệnh | Chạy gì |
|---|---|---|
| Chỉ hạ tầng (backend chạy ngoài compose) | `docker compose --env-file .env -f deploy/compose/docker-compose.yml up -d` | PostgreSQL, Redis |
| Hạ tầng kèm Kafka | thêm `--profile kafka` | thêm Kafka; muốn đẩy sự kiện thì đặt `TRANSFER_EVENTS_KAFKA_ENABLED=true` cho `bank-core` |
| Cả ứng dụng | thêm `--profile app` (kèm `--build`) | thêm Kafka, `bank-core` (chờ Postgres, Redis, Kafka healthy), `frontend` |
| Thêm liên ngân hàng | `--profile app --profile interbank` (kèm `--build`) | thêm `napas-simulator`, `interbank-gateway` (chờ Kafka, simulator, `bank-core` healthy) |

- Trước khi chạy profile `app`: build jar bằng `./mvnw -f backend/pom.xml package -DskipTests` (hoặc `verify`).
- Profile `app` luôn đặt `TRANSFER_EVENTS_KAFKA_ENABLED=true` cho `bank-core` (ghi đè `.env`).
- `bank-core` nhận toàn bộ `.env` qua `env_file`, gồm `TRANSFER_SEEDER_ENABLED` và `DEMO_SEED_*` (khách demo, xem README gốc).
- Địa chỉ: giao diện http://localhost:8081, API http://localhost:8080. Đổi cổng bằng `FRONTEND_PORT`, `BANK_CORE_PORT`.
- `BANK_ENV_FILE` đổi file `env_file` của `bank-core` (mặc định `../../.env`; đường dẫn tương đối tính từ thư mục này).
- Liên ngân hàng: cần `INTERBANK_ENABLED=true` và hai khóa `INTERBANK_*_HMAC_KEY` (xem README gốc). Profile `interbank` không chạy một mình: nó cần `app`.
- Simulator chỉ mở trên `127.0.0.1:8083` (`NAPAS_SIMULATOR_PORT`) vì `/demo/**` không ký. `interbank-gateway` không map cổng ra máy.
- Lệnh đến: `POST /demo/inbound` trên simulator ký bằng khóa đối tác rồi gọi `interbank-gateway /partner/inbound` trong mạng compose (xem README gốc). Trần mỗi lệnh đến: `INTERBANK_INBOUND_MAX_PER_TXN` (mặc định 500.000.000).
- Đối tác không trả lời (kịch bản `NO_REPLY`): lệnh giữ `PENDING`, tiền không được hoàn; `bank-core` truy vấn lại theo lịch giãn dần, quá `INTERBANK_REQUERY_MAX` lần thì đánh dấu `manual_review` (xem README gốc).
- Dừng: `docker compose --env-file .env -f deploy/compose/docker-compose.yml --profile app down` (giữ volume).
