#!/usr/bin/env sh
# Tạo dữ liệu đo tải trên DB cục bộ rồi xuất perf/data/users.csv. KHÔNG chạy trên DB dùng chung.
#   PERF_PASSWORD=... DB_PASSWORD=... sh perf/seed.sh [số người dùng=700] [số dư mở=100000000]
set -eu
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
: "${PERF_PASSWORD:?Đặt PERF_PASSWORD (mật khẩu chung, đúng quy tắc mật khẩu của iam)}"
: "${DB_PASSWORD:?Đặt DB_PASSWORD (mật khẩu Postgres cục bộ)}"
N="${1:-700}"; BAL="${2:-100000000}"
mkdir -p "$ROOT/perf/data"
docker run --rm --network host --user "$(id -u):$(id -g)" \
  -e PGPASSWORD="$DB_PASSWORD" -e PERF_PASSWORD -v "$ROOT/perf":/work -w /work postgres:17 \
  psql -h 127.0.0.1 -p "${DB_PORT:-5432}" -U "${DB_USER:-bank_app}" -d "${DB_NAME:-bank}" \
  -v n="$N" -v bal="$BAL" -f seed.sql
echo "Đã ghi perf/data/users.csv ($N dòng)"
