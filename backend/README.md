# backend
Maven multi-module. Java 25, Spring Boot 4.1.3, Spring Modulith 2.1.3 (ADR-0007, ADR-0008, ADR-0009). Xem ../CLAUDE.md.

| Module | Vai trò |
|---|---|
| `common` | Thư viện dùng chung (error model, correlation-id, che dữ liệu, ký HMAC) |
| `bank-core` | Modular monolith (Spring Modulith); package gốc `vn.mini.bank` |
| `interbank-gateway` | Cầu nối với đối tác liên ngân hàng, cổng 8082. Cần khóa đối tác, khóa nội bộ và Kafka |
| `napas-simulator` | Napas giả lập (REST ký HMAC), cổng 8083. Cần `INTERBANK_PARTNER_HMAC_KEY` |

Các thư mục `signing`, `report-service` chưa có trong build.

## Yêu cầu
Chỉ cần **Docker**. Không cần JDK hay Maven trên máy.

## Build và test (Maven trong Docker)
Chạy ở thư mục gốc dự án (`bank_project/`):

```sh
./mvnw -f backend/pom.xml verify        # biên dịch + test + kiểm tra định dạng
./mvnw -f backend/pom.xml test          # chỉ test
./mvnw -f backend/pom.xml spotless:apply   # tự sửa định dạng code
./mvnw -f backend/pom.xml -pl bank-core -am verify   # chỉ bank-core (và common)
```

`./mvnw` gọi `scripts/mvn.sh`: chạy `docker run` với image `maven:3-eclipse-temurin-25`, gắn thư mục dự án vào `/workspace` và cache thư viện ở `~/.m2/docker-cache` (lần đầu tải thư viện từ mạng, các lần sau nhanh). Đổi image bằng biến `MAVEN_IMAGE`, đổi nơi cache bằng `MAVEN_CACHE_DIR`.

Lỗi thường gặp:
- `permission denied` khi chạy `./mvnw`: `chmod +x mvnw scripts/mvn.sh`.
- `verify` đỏ ở bước `spotless:check`: chạy `spotless:apply` rồi build lại.
- Test dùng Testcontainers (ví dụ `ContainersSmokeTest`) cần Docker: chạy `MVN_DOCKER_SOCKET=1 ./mvnw -f backend/pom.xml verify`. Cách này mount `/var/run/docker.sock` vào container build, tương đương quyền root trên Docker của máy; chỉ bật khi chạy test của dự án này. Mặc định tắt, và khi tắt thì test cần container sẽ lỗi.

## Build image Docker của bank-core
Sau khi `verify` xanh:

```sh
docker build -f backend/bank-core/Dockerfile -t bank-core:dev backend/bank-core
```

Image cần PostgreSQL, Redis và các biến bắt buộc trong `.env`, nên chạy qua compose (profile `app`, xem [deploy/compose](../deploy/compose/README.md)) thay vì `docker run` đơn lẻ.

Image chạy bằng user không phải root, base `eclipse-temurin:25-jre`.
