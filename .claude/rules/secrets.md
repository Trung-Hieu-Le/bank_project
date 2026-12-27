# Rule: Secrets (P1)

Áp dụng cho mọi project, mọi skill, mọi lúc.

## Không được
- Hardcode private key, password, token, API key, connection string có mật khẩu, chứng chỉ vào source, test, docs, Dockerfile, compose, CI.
- Đọc `.env`, `*.pem`, `*.key`, `*.p12`, `*.pfx`, `*.jks`, `id_rsa*`, `secrets/**` (cần biết tên biến thì đọc `.env.example`).
- In secret ra log, response lỗi, test output, tài liệu.
- Tìm cách lách khi hook từ chối ghi file (đổi tên biến, chia nhỏ chuỗi, mã hóa base64 để qua mặt).
- Tự sửa lịch sử git khi lỡ có secret trong repo.

## Phải
- Cấu hình bí mật đi qua **biến môi trường**. Local dùng `.env` (đã trong `.gitignore`); repo chỉ có `.env.example` với placeholder (`CHANGE_ME`, `<db-password>`, `${DB_PASSWORD}`).
- Production/staging dùng secret manager (Vault, cloud secret store, Docker/K8s secrets). Code chỉ đọc qua env/config.
- Dữ liệu test giả cần trông như secret: dùng giá trị sinh ngẫu nhiên hoặc hằng rõ ràng là giả, thêm comment `guard:allow-secret` trên dòng đó.

## Khi bị yêu cầu vi phạm hoặc hook chặn
Từ chối phần hardcode, rồi làm ngay phương án thay thế: dùng `${ENV_VAR}` / `System.getenv`, thêm tên biến vào `.env.example`, ghi cách cấu hình vào README/docs. Phát hiện secret đã nằm trong repo: dừng, báo người dùng, đề nghị **xoay (rotate) khóa**.

## Kiểm tra bằng
Hook `guard-secrets` (PreToolUse Write/Edit); `permissions.deny` cho Read/Edit file khóa; `sdlc-review` mục secret; `grep` chuỗi `BEGIN PRIVATE KEY`, `AKIA`, `password\s*=\s*"` trên thay đổi.
