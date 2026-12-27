#!/usr/bin/env sh
# Chạy kịch bản đo tải trên máy dev (ADR-0015). Chỉ trỏ vào môi trường cục bộ.
#   PERF_PASSWORD=... sh perf/run.sh [host] [port]
# Cần: app đang chạy (compose profile app), dữ liệu perf/data/users.csv (xem perf/README.md).
set -eu
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
: "${PERF_PASSWORD:?Đặt PERF_PASSWORD (mật khẩu chung của tài khoản test)}"
HOST="${1:-127.0.0.1}"
PORT="${2:-8080}"
case "$HOST" in 127.0.0.1|localhost|::1) ;; *) echo "Chỉ chạy với máy cục bộ" >&2; exit 1 ;; esac
[ -f "$ROOT/perf/data/users.csv" ] || { echo "Thiếu perf/data/users.csv" >&2; exit 1; }
docker build -q -t bank-jmeter "$ROOT/perf" >/dev/null
OUT="$ROOT/perf/results/$(date +%Y%m%d-%H%M%S)"
mkdir -p "$OUT"
docker run --rm --network host --user "$(id -u):$(id -g)" \
  -e PERF_PASSWORD \
  -v "$ROOT/perf":/work \
  bank-jmeter -n -t /work/transfer.jmx \
  -Jhost="$HOST" -Jport="$PORT" -Jusers_csv=/work/data/users.csv \
  -l "/work/results/$(basename "$OUT")/result.jtl" \
  -e -o "/work/results/$(basename "$OUT")/report"
echo "Báo cáo: $OUT/report/index.html"
