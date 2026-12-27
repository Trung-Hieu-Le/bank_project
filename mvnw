#!/usr/bin/env sh
# "mvnw" chạy Maven bằng Docker (xem scripts/mvn.sh). Cùng cú pháp: ./mvnw -f backend/pom.xml verify
exec "$(dirname "$0")/scripts/mvn.sh" "$@"
