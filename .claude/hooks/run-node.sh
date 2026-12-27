#!/bin/sh
# Wrapper chạy hook Node, dùng được trên Linux, macOS và Git Bash (Windows).
# Dùng: sh .claude/hooks/run-node.sh <script.mjs> [-FailClosed]
# stdin (JSON của hook) được chuyển nguyên cho node. Exit code của node được giữ nguyên.
script="$1"
fail_closed="$2"
dir="$(cd "$(dirname "$0")" && pwd)"

if ! command -v node >/dev/null 2>&1; then
  if [ "$fail_closed" = "-FailClosed" ]; then
    echo "BỊ CHẶN: không tìm thấy Node.js nên hook bảo vệ secret không chạy được. Cài Node hoặc thêm vào PATH." >&2
    exit 2
  fi
  exit 0
fi

exec node "$dir/$script"
