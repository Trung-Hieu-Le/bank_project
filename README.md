# Mini Core Banking

Hệ thống ngân hàng số thu nhỏ (Spring Boot 4.1, Spring Modulith, Kafka, PostgreSQL, Redis, Vue 3).

- Thông tin kỹ thuật, convention, quy tắc nghiệp vụ: [CLAUDE.md](CLAUDE.md)
- Quy trình làm việc với AI: `.claude/skills/sdlc-*` (brainstorm → plan → BD → DD → code → test → review), quy tắc ở `.claude/rules/`.
- Tài liệu thiết kế nằm ở `docs/` trên máy phát triển, không đưa lên git.
- CI: [.github/workflows/ci.yml](.github/workflows/ci.yml) (test backend và frontend).

Trạng thái: đã có `iam`, mở tài khoản, chuyển tiền nội bộ và liên ngân hàng, thông báo biến động số dư, cập nhật realtime qua WebSocket (backend và frontend Vue). Chưa đo hiệu năng chuyển tiền nội bộ. Chưa có bản demo online.

## Chạy thử cả ứng dụng
1. Sao chép `.env.example` thành `.env`, thay mọi `CHANGE_ME`. `JWT_SIGNING_KEY` phải là Base64 của ít nhất 32 byte (`openssl rand -base64 48`), sai dạng thì `bank-core` không khởi động; `OTP_HMAC_SECRET` tối thiểu 16 ký tự.
2. Để có tiền mà chuyển thử, đặt thêm trong `.env`:
   - `TRANSFER_SEEDER_ENABLED=true`
   - `DEMO_SEED_PHONE` (một SĐT giả dạng `09xxxxxxxx`, khác `ADMIN_SEED_PHONE`)
   - `DEMO_SEED_PASSWORD` (do bạn đặt: tối thiểu 8 ký tự, có chữ và số)
   - `DEMO_SEED_AMOUNT` (tùy chọn, mặc định 100000000 VND)
   - Muốn thử chuyển từ 10 triệu (cần OTP): `TRANSFER_OTP_EXPOSE=true` **và** `SPRING_PROFILES_ACTIVE=demo`. Thiếu profile thì ứng dụng không khởi động.
Cần Docker và Docker Compose v2. `./mvnw` cần JDK 25; không có thì thay bằng `scripts/mvn.sh` (chạy Maven trong container). Mọi lệnh chạy ở thư mục `bank_project/`.

3. Build jar rồi chạy (Kafka được bật kèm, xem [deploy/compose](deploy/compose/README.md)):
   ```sh
   ./mvnw -f backend/pom.xml package -DskipTests
   docker compose --env-file .env -f deploy/compose/docker-compose.yml --profile app up -d --build
   ```
4. Mở http://localhost:8081, đăng nhập bằng SĐT/mật khẩu demo (tên hiển thị `demo0`). Đăng ký thêm tài khoản của bạn, mở tài khoản thanh toán, rồi chuyển từ `demo0` sang.

Seeder chỉ tạo đúng một khách `demo0` với một tài khoản; khởi động lại không nạp thêm tiền. Đổi `DEMO_SEED_PHONE` sau khi đã seed sẽ làm ứng dụng dừng khởi động.

## Chuyển liên ngân hàng
Trên giao diện: trang Chuyển tiền (`/transfer`), chọn "Liên ngân hàng". Phần dưới là chạy thử bằng curl.

Thêm `interbank-gateway` và `napas-simulator` (ngân hàng đối tác giả: `DEMOB`, `DEMOC`).

1. Làm bước 1–2 ở trên, rồi đặt thêm trong `.env`:
   - `INTERBANK_ENABLED=true`
   - `INTERBANK_PARTNER_HMAC_KEY` và `INTERBANK_INTERNAL_HMAC_KEY`: hai giá trị khác nhau, tối thiểu 32 byte (`openssl rand -base64 48`). Giá trị mẫu `CHANGE_ME` quá ngắn nên ứng dụng không khởi động.
2. Build và chạy với **cả hai** profile:
   ```sh
   ./mvnw -f backend/pom.xml package -DskipTests
   docker compose --env-file .env -f deploy/compose/docker-compose.yml --profile app --profile interbank up -d --build
   ```
3. Đăng nhập khách demo và lấy tài khoản nguồn (cần `curl`, `jq`):
   ```sh
   API=http://localhost:8080            # đổi nếu đặt BANK_CORE_PORT
   SIM=http://127.0.0.1:8083            # đổi nếu đặt NAPAS_SIMULATOR_PORT

   read -r  -p "SĐT demo (DEMO_SEED_PHONE): " PHONE
   read -rs -p "Mật khẩu demo: " PASS; echo
   TOKEN=$(jq -n --arg p "$PHONE" --arg w "$PASS" '{phone:$p,password:$w}' |
     curl -s "$API/auth/login" -H 'Content-Type: application/json' -d @- | jq -r .accessToken)
   SRC=$(curl -s "$API/accounts" -H "Authorization: Bearer $TOKEN" | jq -r '.[0].accountId')
   ```
4. Hai hàm dùng cho cả ba ca (số tài khoản nhận là số giả; số bắt đầu bằng `000` nghĩa là không tồn tại):
   ```sh
   scenario() {
     curl -s "$SIM/demo/scenario" -H 'Content-Type: application/json' -d "{\"scenario\":\"$1\"}"; echo
   }
   send() {   # in kết quả tạo lệnh, giữ mã lệnh trong $REF
     RES=$(curl -s "$API/interbank/transfers" \
       -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
       -H "Idempotency-Key: $(cat /proc/sys/kernel/random/uuid)" \
       -d "{\"sourceAccountId\":\"$SRC\",\"bankCode\":\"DEMOB\",\"accountNumber\":\"1234567890\",\"amount\":\"150000\",\"note\":\"thu nghiem\"}")
     echo "$RES" | jq .
     REF=$(echo "$RES" | jq -r .transferRef)
   }
   status()  { curl -s "$API/interbank/transfers/$REF" -H "Authorization: Bearer $TOKEN" | jq .; }
   balance() { curl -s "$API/accounts" -H "Authorization: Bearer $TOKEN" | jq -r '.[0].balance'; }
   ```
5. Chạy từng ca. Tạo lệnh trả `202` với `status: PENDING` (tiền đã trừ); kết quả đến sau qua Kafka.
   ```sh
   # SUCCESS: vài giây sau là COMPLETED, số dư giảm 150000
   balance; scenario SUCCESS; send; sleep 5;  status; balance

   # REJECT: FAILED, errorCode PARTNER_REJECTED; tiền được hoàn, số dư như trước khi gửi
   balance; scenario REJECT;  send; sleep 5;  status; balance

   # DELAY: đối tác ghi nhận rồi trả lời chậm 10 giây; gateway hết hạn đọc (5 giây), gọi lại cùng mã
   # lệnh và nhận kết quả đã lưu -> COMPLETED
   balance; scenario DELAY;   send; sleep 10; status; balance

   # NO_REPLY: đối tác không trả lời, không ghi nhận. Lệnh giữ PENDING và tiền KHÔNG được hoàn
   # (timeout không phải thất bại)
   balance; scenario NO_REPLY; send; sleep 20; status; balance

   # Đối tác trả lời lại: lần truy vấn sau (30-60 giây kể từ lúc tạo lệnh) không thấy mã nên gửi lại
   # cùng mã -> COMPLETED
   scenario SUCCESS; sleep 45; status; balance   # SUCCESS cũng là kịch bản mặc định
   ```

6. Lệnh đến (ngân hàng khác chuyển vào): simulator ký bằng khóa đối tác, gọi `interbank-gateway`, gateway kiểm chữ ký rồi chuyển cho `bank-core` ghi có. Lấy số tài khoản demo rồi gửi:
   ```sh
   scenario SUCCESS
   # danh sách tài khoản chỉ có số đã che; số đầy đủ lấy riêng (chỉ chủ tài khoản)
   DEST=$(curl -s "$API/accounts/$SRC/number" -H "Authorization: Bearer $TOKEN" | jq -r .accountNumber)
   inbound() {   # $1 = số tài khoản đích, $2 = mã giao dịch đối tác (bỏ trống để sinh mới)
     jq -n --arg a "$1" --arg t "$2" '{bankCode:"DEMOB",accountNumber:$a,amount:"200000",note:"thu nghiem"}
       + (if $t == "" then {} else {partnerTxnId:$t} end)' |
       curl -s "$SIM/demo/inbound" -H 'Content-Type: application/json' -d @- | jq .
   }
   balance; inbound "$DEST" ""; balance          # ACCEPTED, số dư tăng 200000

   # Đối tác gửi lại cùng mã (ví dụ vì hết hạn chờ): vẫn ACCEPTED nhưng không ghi có thêm
   TXN=NPI-$(date +%s); inbound "$DEST" "$TXN"; inbound "$DEST" "$TXN"; balance   # chỉ tăng một lần

   # Kịch bản DUPLICATE: simulator tự gửi hai lần cùng một lệnh đến
   scenario DUPLICATE; inbound "$DEST" ""; balance; scenario SUCCESS

   # Tài khoản không tồn tại hoặc đã đóng: REJECTED, không ghi gì vào sổ
   inbound 999999999999 ""
   ```
   `attempts[].status` bằng `0` hoặc `503` nghĩa là chưa biết kết quả: gửi lại với đúng `partnerTxnId` đã in ra. Lệnh đến được ghi có thì hiện trong lịch sử tài khoản và tạo thông báo. Mỗi lệnh đến tối đa 500.000.000 VND (`INTERBANK_INBOUND_MAX_PER_TXN`); vượt thì `REJECTED` với `AMOUNT_LIMIT_EXCEEDED`.

- Lệnh `PENDING` được `bank-core` hỏi lại đối tác, giãn dần (30 giây × 2ⁿ, tối đa 10 phút). Sau `INTERBANK_REQUERY_MAX` lần (mặc định 10, khoảng 1 giờ) lệnh được đánh dấu `manual_review` và không hỏi nữa; tiền không tự hoàn, kết quả đến muộn vẫn được áp.
- Số tiền từ 10 triệu cần OTP (xem mục trên), ở đây dùng 150000 nên không cần.
- Simulator giữ lệnh trong bộ nhớ: khởi động lại là mất.
- Nhiều lần `NO_REPLY` liên tiếp có thể mở circuit breaker của gateway (30 giây): lệnh gửi trong lúc đó cũng giữ `PENDING`.
- `INTERBANK_ENABLED=true` mà không bật `--profile interbank` thì tra tên người nhận thất bại (`PARTNER_UNAVAILABLE`), không tạo lệnh.

### Đối soát, correlationId, metric
- `bank-core` đối soát mỗi `INTERBANK_RECONCILIATION_INTERVAL_MINUTES` phút (mặc định 60, lần đầu sau đúng một chu kỳ): so lệnh với sao kê đối tác (bỏ qua lệnh mới hơn 5 phút) và kiểm số dư tài khoản bù trừ. Chỉ ghi điểm lệch, không sửa tiền. `ADMIN` xem ở `GET /admin/interbank/reconciliation?page&size` (chỉ các điểm còn mở). Simulator khởi động lại làm mất sao kê, nên lệnh trong hai ngày gần nhất sẽ bị báo `MISSING_AT_PARTNER`.
- Một giao dịch tra được ở log cả ba service theo `correlationId` (header `X-Correlation-Id`, hoặc trường cùng tên trong log):
  ```sh
  docker compose --env-file .env -f deploy/compose/docker-compose.yml --profile app --profile interbank \
    logs bank-core interbank-gateway napas-simulator | grep <correlationId>
  ```
- Metric `interbank_*` mặc định không phơi qua HTTP. Đặt `MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE=health,metrics` trong `.env` rồi gọi `$API/actuator/metrics/interbank_transfer_total` bằng token `ADMIN`.

## Cổng và file env
Cổng chỉ mở trên `127.0.0.1`. Nếu cổng đã bị chiếm, đặt `FRONTEND_PORT` (mặc định 8081), `BANK_CORE_PORT` (8080) hoặc `NAPAS_SIMULATOR_PORT` (8083) trong `.env` hay trước lệnh: `FRONTEND_PORT=8091 docker compose ...`.

Dùng file env khác `.env`: truyền cho cả nội suy lẫn `bank-core`, đường dẫn tuyệt đối:
```sh
BANK_ENV_FILE=/path/to/demo.env docker compose --env-file /path/to/demo.env -f deploy/compose/docker-compose.yml --profile app up -d
```

## Vận hành Docker
Đặt lối tắt cho gọn:
```sh
dc() { docker compose --env-file .env -f deploy/compose/docker-compose.yml --profile app "$@"; }
```
Đang chạy liên ngân hàng thì thêm `--profile interbank` vào hàm, nếu không `dc down` bỏ sót hai service đó.

| Mục đích | Lệnh |
|---|---|
| Xem trạng thái | `dc ps` |
| Xem log | `dc logs -f bank-core` (hoặc `frontend`, `postgres`, `redis`, `kafka`) |
| Chỉ build image | `dc build` |
| Build lại không dùng cache | `dc build --no-cache` |
| Cập nhật sau khi sửa code | build lại jar (nếu sửa backend) rồi `dc up -d --build` |
| Tạm dừng / chạy tiếp | `dc stop` / `dc start` |
| Dừng và xóa container, **giữ dữ liệu** | `dc down` |

### Dọn dẹp
| Lệnh | Xóa gì |
|---|---|
| `dc down --rmi local` | Container và image `bank-core`, `frontend` do dự án build |
| `dc down -v` | **Xóa cả dữ liệu** PostgreSQL, Redis, Kafka của dự án, không khôi phục được |
| `docker image prune` | Image không gắn tag (**của mọi dự án trên máy**) |
| `docker builder prune` | Cache build (**của mọi dự án trên máy**) |
| `docker system prune` | Container đã dừng, network không dùng, image không gắn tag, cache build (**của mọi dự án trên máy**) |

Không thêm `--volumes` vào `docker system prune` nếu chưa chắc: nó xóa cả volume không dùng.
