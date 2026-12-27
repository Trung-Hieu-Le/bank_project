---
name: sdlc-init
description: Khởi tạo nền tảng quy trình SDLC cho một project (CLAUDE.md, cây docs/, .env.example, .gitignore, khung thư mục). Dùng khi bắt đầu project mới hoặc khi project chưa có CLAUDE.md/docs.
disable-model-invocation: true
---

# sdlc-init

Dựng khung để các skill `sdlc-*` khác chạy được. Không viết code nghiệp vụ.

## Đọc trước
- `.claude/rules/*.md` (luôn tuân thủ).
- `CLAUDE.md` nếu đã có (không ghi đè; chỉ bổ sung phần thiếu và hỏi trước).

## Đầu vào
Mô tả project do người dùng cung cấp: mục tiêu, stack, kiến trúc mong muốn, ngôn ngữ tài liệu, cấu trúc thư mục dự kiến. Thiếu điều gì quan trọng thì hỏi trước khi ghi file.

## Việc làm
1. Xác nhận phiên bản mới nhất của các công nghệ trong stack (tra WebSearch/context7, không dựa vào trí nhớ). Ghi lại phiên bản và ngày kiểm tra.
2. Tạo `CLAUDE.md` từ `templates/CLAUDE.md.tmpl` (giữ dưới ~200 dòng vì nạp vào mọi phiên; nội dung dài tách sang `docs/` hoặc skill): mục tiêu, stack + phiên bản, kiến trúc, convention code, quy tắc nghiệp vụ riêng, ngôn ngữ tài liệu, lệnh build/test.
3. Tạo cây tài liệu:
   - `docs/00-requirements/`, `docs/plan/`, `docs/01-bd/`, `docs/02-dd/`, `docs/03-adr/`, `docs/04-test/`
   - mỗi thư mục có `README.md` ngắn nói chứa gì.
   - `docs/glossary.md`: bảng thuật ngữ (Thuật ngữ | Định nghĩa | Không dùng), nguồn chân lý cho mọi tài liệu.
4. Tạo `.env.example` (chỉ tên biến + placeholder) và `.gitignore` (có `.env`, `*.pem`, `*.key`, `secrets/`, thư mục build/IDE).
5. Tạo khung thư mục theo cấu trúc người dùng mô tả, mỗi thư mục một `README.md` mô tả vai trò. Không tạo code, không `git init`.
6. Kiểm tra `.claude/rules/`, `.claude/agents/` (`doc-reviewer`, `code-reviewer`) và `settings.json` có mặt; nếu thiếu, báo người dùng (không tự ghi cấu hình ngoài project).

## Đầu ra
`CLAUDE.md`, `docs/**`, `.env.example`, `.gitignore`, khung thư mục + README.

## Gate
Dừng và chờ người dùng duyệt `CLAUDE.md` và cấu trúc trước khi sang `sdlc-brainstorm`.

## Không được
Viết code nghiệp vụ, `git init`, ghi đè `CLAUDE.md` đã có mà không hỏi, đặt giá trị thật vào `.env.example`, đoán phiên bản công nghệ thay vì tra.

## Checklist trước khi báo xong
- [ ] Mỗi phiên bản trong stack có nguồn và ngày kiểm tra
- [ ] `CLAUDE.md` đủ mục tiêu, stack, kiến trúc, convention, lệnh build/test và ≲ 200 dòng
- [ ] Cây `docs/` và `docs/glossary.md` có mặt, mỗi thư mục có README
- [ ] `.env.example` chỉ có placeholder; `.gitignore` chặn `.env`, khóa, `secrets/`
- [ ] `.claude/rules/`, `agents/`, `settings.json` có mặt
