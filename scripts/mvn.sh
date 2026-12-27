#!/usr/bin/env sh
# Chạy Maven trong container (không cần JDK/Maven cục bộ). Dùng: scripts/mvn.sh -f backend/pom.xml verify
#
# Test dùng Testcontainers cần Docker: đặt MVN_DOCKER_SOCKET=1 để mount /var/run/docker.sock.
# CẢNH BÁO: ai điều khiển được docker.sock thì điều khiển được cả Docker của máy chủ (tương đương root).
# Khi bật, container dùng mạng của máy (--network host) để Testcontainers truy cập cổng qua localhost.
# Chỉ bật khi chạy test integration của chính dự án này; mặc định TẮT.
set -eu
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
IMAGE="${MAVEN_IMAGE:-maven:3-eclipse-temurin-25}"
CACHE="${MAVEN_CACHE_DIR:-$HOME/.m2/docker-cache}"
mkdir -p "$CACHE"

SOCKET_ARGS=""
if [ "${MVN_DOCKER_SOCKET:-0}" = "1" ]; then
  SOCK_GID="$(stat -c '%g' /var/run/docker.sock)"
  SOCKET_ARGS="-v /var/run/docker.sock:/var/run/docker.sock --group-add $SOCK_GID --network host"
fi

# shellcheck disable=SC2086
exec docker run --rm \
  --user "$(id -u):$(id -g)" \
  -e HOME=/tmp \
  $SOCKET_ARGS \
  -v "$ROOT":/workspace \
  -v "$CACHE":/m2 \
  -w /workspace \
  "$IMAGE" \
  mvn -Dmaven.repo.local=/m2 "$@"
