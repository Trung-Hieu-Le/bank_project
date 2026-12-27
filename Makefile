# Lối tắt. Tất cả chạy trong Docker (không cần JDK/Node cục bộ). Xem CLAUDE.md mục Lệnh.
.PHONY: be-build be-modularity be-verify-it fe-install fe-build up down

be-build:       ## backend: Spotless + compile + đóng gói, không chạy test
	./mvnw -f backend/pom.xml verify -DskipTests

be-modularity:  ## backend: kiểm ranh giới module (không cần Docker socket)
	./mvnw -f backend/pom.xml verify -Dtest=ModularityTests,MoneyTest -Dsurefire.failIfNoSpecifiedTests=false

be-verify-it:   ## backend: đầy đủ, gồm Testcontainers (mount docker.sock, quyền tương đương root: tự chạy có chủ đích)
	MVN_DOCKER_SOCKET=1 ./mvnw -f backend/pom.xml verify

fe-install:
	scripts/npm.sh ci

fe-build:
	scripts/npm.sh run build

up:             ## hạ tầng local (Postgres, Redis); chạy cả ứng dụng: docker compose --profile app --env-file .env -f deploy/compose/docker-compose.yml up -d
	docker compose --env-file .env -f deploy/compose/docker-compose.yml up -d

down:           ## dừng, KHÔNG xóa volume
	docker compose --env-file .env -f deploy/compose/docker-compose.yml down
