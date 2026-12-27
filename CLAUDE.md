# Mini Core Banking

## Mục tiêu
Mô phỏng một hệ thống ngân hàng số thu nhỏ: đăng ký/đăng nhập, mở tài khoản, chuyển tiền nội bộ và liên ngân hàng, sổ cái kép, thông báo biến động số dư, cập nhật realtime. Trọng tâm kỹ thuật: Spring Boot, microservices + event-driven, PostgreSQL/Redis, Kafka, tích hợp liên ngân hàng (kiểu Napas, REST + HMAC), bảo mật, test tự động và quy trình làm việc có AI.

## Ngôn ngữ tài liệu
Tiếng Việt cho BD/DD/ADR/plan/test-spec; thuật ngữ kỹ thuật giữ tiếng Anh. Code, tên biến, commit message: tiếng Anh.

## Stack (kiểm tra lần cuối: 2026-12-27; Boot 4.1.x theo ADR-0007)
| Thành phần | Công nghệ | Phiên bản | Nguồn / ghi chú |
|---|---|---|---|
| Ngôn ngữ | Java | 25 (LTS) | Spring Framework 7 tối ưu cho Java 25 |
| Framework | Spring Boot | 4.1.3 | Spring Security 7.1.3, Framework 7.0.11, Jackson 3 `tools.jackson`. Autoconfigure tách module, starter đổi tên (`spring-boot-starter-webmvc`, `-flyway`, `-security-oauth2-resource-server`): **không viết theo API Boot 3** |
| Module hóa | Spring Modulith | 2.1.3 | Dòng 2.x cho Boot 4; `ModularityTests` kiểm ranh giới (ADR-0009) |
| Build | Maven (multi-module), chạy trong Docker | `./mvnw` = script Docker (`scripts/mvn.sh`), image `maven:3-eclipse-temurin-25` | Không cần JDK cục bộ; xem `backend/README.md` |
| Message broker | Apache Kafka (KRaft) | image `apache/kafka:4.2.2`, client theo BOM | ADR-0014. Không dùng RabbitMQ |
| DB chính | PostgreSQL | image `postgres:17`, driver theo BOM (42.7.14) | |
| ORM (đọc/CRUD) | Spring Data JPA + Hibernate | theo BOM (Hibernate 7.4.15.Final) | ADR-0013: chỉ iam/account(đọc)/audit; đường tiền giữ `JdbcClient`; `ddl-auto=none` |
| Migration | Flyway | theo BOM (12.4.0) | `spring-boot-starter-flyway` + `flyway-database-postgresql` |
| Cache, phiên, rate limit, OTP | Redis | image `redis:7` | ADR-0005, ADR-0011; script Lua ở `resources/redis/` |
| Realtime | WebSocket | theo BOM | ADR-0020 |
| Resilience | Resilience4j (retry, circuit breaker) | 2.4.0 | ADR-0018; dùng ở `interbank-gateway` |
| Test | JUnit 5 + Testcontainers; Vitest | Testcontainers theo BOM (2.0.5); Vitest 5.1.2 | Testcontainers 2.x: artifact `testcontainers-junit-jupiter`, `testcontainers-postgresql`. Frontend theo ADR-0016; tải bằng JMeter (ADR-0015) |
| Frontend | Vue 3 + Vite + TypeScript | Vue 3.5.47, Vite 8.4.2 | Pinia, Vue Router, Tailwind |
| Node | Node.js | 26 (LTS) | Vite yêu cầu `^20.19 \|\| >=22.12` |
| Hạ tầng | Docker Compose; CI GitHub Actions | | Swarm, K8s/Helm: chưa có file |
| Quan sát | Actuator, metric Micrometer, correlation-id | theo BOM | ELK, Prometheus, Grafana, OpenTelemetry: chưa cấu hình |
| Bí mật | Biến môi trường | | Vault: chưa tích hợp |

Ghi chú phiên bản: `typescript` mới nhất trên npm là 7.0.2 nhưng template `create-vite` đang ghim `~6.0.3`: dùng bản của template, không tự nâng khi chưa kiểm chứng. Không dùng Oracle: PostgreSQL (PL/pgSQL, partition, `EXPLAIN ANALYZE`) thay thế cho phần tuning.

## Kiến trúc
- `bank-core`: **modular monolith** (Spring Modulith). Mỗi module là một feature, ranh giới được kiểm tra bằng `ApplicationModules.verify()`.
- `interbank-gateway`, `napas-simulator`: service chạy riêng. `bank-core` và gateway giao tiếp bất đồng bộ qua Kafka, kèm API nội bộ `/internal/interbank/**`; gateway và simulator dùng REST ký HMAC (ADR-0017).
- Event trong monolith dùng Modulith event publication registry (outbox, ADR-0012); giữa service dùng Kafka.
- `signing`, `report-service`: mới có README, chưa có code.
- Chạy đầy đủ bằng `docker compose` (profile `app`, `interbank`). Profile Spring `demo`/`test` chỉ nới một số kiểm tra cấu hình (ví dụ cho phép hiện OTP). Chưa có bản demo online; phương án đang đề xuất: `docs/plan/codespaces-cicd.md` (Draft).

```mermaid
flowchart LR
  FE[Vue frontend + nginx] -- REST / WebSocket --> GW[bank-core]
  GW --> DB[(PostgreSQL)]
  GW --> RD[(Redis)]
  GW <-- Kafka --> IBG[interbank-gateway]
  IBG -- REST + HMAC --> NAP[napas-simulator]
```

## Cấu trúc thư mục
```
bank_project/
├── CLAUDE.md
├── .claude/            # rules/, skills/, agents/, hooks/, settings.json
├── .github/workflows/  # ci.yml: test backend và frontend (PR và push vào main, develop)
├── docs/               # không đưa lên git (.gitignore): glossary.md, 00-requirements, plan, 01-bd, 02-dd, 03-adr, 04-test
├── backend/            # Maven multi-module
│   ├── common/         # error model, idempotency, correlation-id, che dữ liệu, HMAC, money
│   ├── bank-core/      # modules: iam, account, ledger, transfer, interbank, notification, realtime, audit, demo; chưa có: payment, lending, openapi
│   ├── interbank-gateway/  # Napas (REST + HMAC); đối soát nằm ở bank-core; Citad (file batch) chưa làm
│   ├── napas-simulator/    # REST server giả lập Napas
│   ├── signing/        # chưa có code
│   └── report-service/ # chưa có code
├── frontend/           # Vue 3 + Vite + TS
├── db/                 # dành cho PL/pgSQL, tuning; chưa có file (Flyway migration ở backend/bank-core/src/main/resources/db/migration)
├── deploy/             # compose/ (đang dùng); swarm/, render/, k8s/ mới có README
├── observability/      # chưa có cấu hình
├── scripts/            # mvn.sh, npm.sh (chạy trong Docker)
└── perf/               # kịch bản đo tải
```

## Convention
- **Package-by-feature + hexagonal nhẹ** trong mỗi module: `api` (controller, DTO) · `application` (use case/service) · `domain` (entity, quy tắc) · `infra` (repository, client, messaging). `domain` không phụ thuộc Spring/infra.
- Module chỉ gọi nhau qua API công khai của module (package gốc) hoặc sự kiện, không truy cập `infra`/`domain` của module khác.
- DTO tách khỏi entity. Lỗi theo một error model chung (mã lỗi ổn định + `correlationId`).
- Audit lưu ở PostgreSQL (bảng `audit_log`); dự án không dùng MongoDB (chủ dự án bỏ 2026-12-24).
- Phân quyền: ngoài danh sách công khai, mọi request phải xác thực và mỗi endpoint khai báo `@PreAuthorize`. Ngoại lệ đã ghi nhận (2026-12-24, DD iam D5): endpoint thiếu `@PreAuthorize` không bị từ chối lúc chạy (người dùng đã xác thực vẫn gọi được), chỉ bị chặn bởi test `EveryEndpointDeclaresAccessTest`.
- Cấu hình qua `application.yml` + biến môi trường; không giá trị thật trong repo.
- Test: unit cho domain; integration với Testcontainers (Postgres, Kafka thật); test ranh giới Modulith; JMeter cho đường nóng.
- Migration Flyway đánh số, không sửa migration đã áp dụng.
- Commit: Conventional Commits, tiếng Anh. Người dùng tự commit/push.

## Quy tắc nghiệp vụ ngân hàng (bất biến)
1. **Tiền**: `BigDecimal`/`NUMERIC`, tuyệt đối không `float`/`double`. Đơn vị và scale chốt trong ADR.
2. **Sổ cái kép (double-entry)**: mỗi giao dịch ghi ≥ 2 bút toán cân bằng (tổng nợ = tổng có), bút toán **bất biến** (sửa sai bằng bút toán đảo, không UPDATE/DELETE). Số dư suy ra từ sổ cái hoặc được đối chiếu với nó.
3. **Idempotency**: mọi API ghi tiền nhận `Idempotency-Key`; gửi lại cùng key trả lại cùng kết quả, không tạo giao dịch mới. Ngoại lệ đã ghi nhận (2026-12-24, ADR-0003): bước xác nhận OTP `POST /transfers/{ref}/confirm` không dùng `Idempotency-Key`, idempotent theo mã tham chiếu.
4. **Đồng thời**: chống ghi đè số dư (khóa lạc quan/bi quan có chủ đích), không âm số dư trừ khi nghiệp vụ cho phép.
5. **Timeout ≠ thất bại**: gọi liên ngân hàng bị timeout/không rõ kết quả → trạng thái `PENDING`, truy vấn lại/đối soát; không tự hoàn tiền khi chưa chắc.
6. **Audit**: mọi thao tác nhạy cảm có audit trail (ai, khi nào, gì, kết quả), không sửa được.
7. **Dữ liệu nhạy cảm** (số tài khoản, số thẻ, CCCD, OTP, token): che khi log, mã hóa khi lưu theo thiết kế, không trả thừa.
8. **Correlation-id** xuyên suốt request, event, log.

## Lệnh
| Việc | Lệnh |
|---|---|
| Build + test backend (Docker) | `./mvnw -f backend/pom.xml verify` (xem `backend/README.md`) |
| Test có Testcontainers | `MVN_DOCKER_SOCKET=1 ./mvnw -f backend/pom.xml verify` (mount docker.sock, xem `backend/README.md`) |
| Chạy hạ tầng local | `docker compose --env-file .env -f deploy/compose/docker-compose.yml up -d` |
| Chạy cả ứng dụng | build jar (`package -DskipTests`) rồi thêm `--profile app` (và `--profile interbank`) `up -d --build`; xem `README.md` |
| Frontend cài + build (Docker) | `scripts/npm.sh ci` · `scripts/npm.sh run build` (xem ADR-0010) |
| Frontend test | `scripts/npm.sh run test` |
| Frontend dev | `scripts/npm.sh run dev -- --host` (proxy `/api` → `VITE_BACKEND_URL`) |
| Lối tắt | `make be-modularity`, `make fe-build` (xem `Makefile`) |

Hook chạy qua `sh .claude/hooks/run-node.sh` (Linux/macOS/Git Bash); cần `node` trong PATH, thiếu thì hook secret chặn (fail-closed). `run-node.ps1` là bản cũ cho Windows, không còn dùng.

## Rules
Quy tắc chung (secret, git, dữ liệu nhạy cảm, bảo mật ứng dụng, toàn vẹn, gate, chất lượng) nằm ở `.claude/rules/` và được nạp tự động; không lặp lại ở đây. Tổng quan bộ AI: `.claude/README.md`. Workflow làm feature: `/sdlc-feature` (brainstorm → plan → BD → DD → code → test → review). Kèm `sdlc-doc-review`, `sdlc-debug`, `sdlc-bugfix`, `sdlc-prompt`, và subagent chỉ-đọc `doc-reviewer`/`code-reviewer`.
