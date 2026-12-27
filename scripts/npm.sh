#!/usr/bin/env sh
# Chạy npm trong container (máy không cần Node mới). Dùng: scripts/npm.sh install | run build | ...
# Chạy trong frontend/. Không mount docker.sock.
set -eu
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
IMAGE="${NODE_IMAGE:-node:26}"
exec docker run --rm \
  --user "$(id -u):$(id -g)" \
  -e HOME=/tmp -e npm_config_cache=/tmp/npm-cache \
  -v "$ROOT/frontend":/app \
  -w /app \
  "$IMAGE" \
  npm "$@"
