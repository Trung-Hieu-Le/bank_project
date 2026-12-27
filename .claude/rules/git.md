# Rule: Git (P1)

Người dùng tự `git init`, `commit`, `push`. AI **không** làm các việc đó, kể cả khi được nhờ trong lúc làm việc.

## Không được
- `git commit`, `push`, `merge`, `rebase`, `reset --hard`, `clean`, `checkout --`, `restore`, `branch -D/-d`.
- Mọi lệnh có `--force`, `--force-with-lease`, `--no-verify`.
- Tạo/sửa `.git/`, hook của git, cấu hình git của người dùng.
- Tìm cách vòng qua việc bị chặn (script, alias, công cụ khác gọi git).

## Phải
- Chỉ dùng lệnh đọc: `git status`, `diff`, `log`, `show`, `blame`.
- Cuối mỗi khối công việc, **đề xuất** commit message (Conventional Commits: `feat|fix|docs|test|refactor|chore(scope): mô tả`, tiếng Anh) và danh sách file thay đổi.
- Một khối công việc = một thay đổi review độc lập; không trộn refactor không liên quan vào feature.

## Khi bị yêu cầu vi phạm
Nói rõ không commit/push, đưa sẵn: danh sách file, commit message đề xuất, và lệnh để người dùng tự chạy (viết ra, không thực thi). Cần xem lịch sử/khác biệt thì dùng lệnh đọc.

## Kiểm tra bằng
`permissions.deny` trong `.claude/settings.json` (cả `Bash` và `PowerShell`); `git log` không có commit do AI tạo.
