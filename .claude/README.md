# Bộ AI cho project (`.claude/`)

Gồm ba lớp phối hợp. Dùng chung được cho mọi project (copy sang `~/.claude` khi cần).

| Lớp | Là gì | Vai trò | Ở đâu |
|---|---|---|---|
| **Rule** (lớp ngoài) | Ranh giới "không được vượt" | An toàn: luôn có hiệu lực dù đang chạy workflow, skill hay làm việc tự do | `rules/`, `settings.json` (deny/ask), `hooks/` |
| **Workflow** | Quy trình nhiều bước, có gate, khai báo bước tuần tự/song song, checklist | *Làm đúng quy trình* | `skills/sdlc-feature`, `skills/sdlc-bugfix` |
| **Skill** | Năng lực cho một bước, có đầu ra và checklist chất lượng | *Làm đúng chất lượng* | `skills/sdlc-*` |
| **Agent** | Subagent context sạch, quyền tool bị giới hạn | Review độc lập | `agents/` |

Theo tài liệu chính thức, `.claude/workflows/*.js` là **dynamic workflow** (script JavaScript điều phối nhiều subagent tự động, chạy bằng `/<tên>`), khác với "workflow" kiểu `.agent/workflows/*.md` (không có trong tài liệu). Workflow ở đây là **skill điều phối có gate duyệt của người** (`disable-model-invocation: true`, chỉ chạy khi gọi `/sdlc-feature`), vì quy trình cần dừng chờ duyệt; dynamic workflow `.js` hợp cho việc tự động hóa song song không cần duyệt giữa chừng (vd review nhiều chiều cùng lúc).

## Cách chúng phối hợp (ví dụ: feature "chuyển tiền")
1. `/sdlc-feature internal-transfer` chạy workflow: brainstorm → plan → BD → DD → code → test → review, dừng ở mỗi gate.
2. Mỗi bước gọi skill tương ứng: `sdlc-bd` viết đúng khuôn BD, truy vết, không bịa; `sdlc-review` giao `code-reviewer` soi 5 chiều.
3. Suốt quá trình rule chặn ngoài luồng: ghi secret bị hook từ chối; `git commit` bị `deny`; `docker compose down -v` buộc hỏi; viết code khi DD chưa `Approved` bị `workflow-gates.md` chặn. Bị chặn thì AI từ chối theo mẫu (nói không làm gì + dẫn rule + đề xuất cách thay thế) rồi làm tiếp phần hợp lệ.

## Cấu trúc skill chuẩn
```
skills/<tên>/
├── SKILL.md        # bắt buộc, gọn (≲150 dòng)
├── references/     # tài liệu dài, chỉ nạp khi cần (checklist, chuẩn tham chiếu)
├── templates/      # khuôn đầu ra (tài liệu, báo cáo)
├── examples/       # mẫu tốt và xấu (few-shot)
└── scripts/        # việc lặp, xác định: để máy làm, không mô tả bằng văn xuôi
```
Frontmatter: `name` (= tên thư mục) · `description` (làm gì **và khi nào dùng**, đây là thứ Claude dùng để chọn skill) · `argument-hint` · `disable-model-invocation: true` cho skill có tác động lớn/chỉ người dùng gọi · `allowed-tools` tối thiểu nếu cần.

Thân SKILL.md theo thứ tự: **Đọc trước → Việc làm → Đầu ra → Gate → Không được → Checklist trước khi báo xong**.

Nguyên tắc: một skill một việc · mô tả bằng điều kiện kiểm tra được thay vì tính từ · ví dụ hơn lời khuyên · nội dung dài đẩy sang `references/` (nạp theo nhu cầu) · việc xác định được bằng máy thì đưa vào script/hook · đã có rule thì skill chỉ dẫn chiếu, không chép lại.

## Cấu trúc rule chuẩn
`Không được · Phải · Khi bị yêu cầu vi phạm (từ chối + dẫn rule + đề xuất thay thế) · Kiểm tra bằng`, gắn mức P1/P2/P3 theo ảnh hưởng. Xem `rules/00-principles.md`.

## Danh sách
- Rule: `00-principles`, `secrets` (P1), `git` (P1), `data-protection` (P1), `security` (P1/P2, checklist S01–S10 ở `sdlc-review/references/security.md`), `system-integrity` (P1/P2), `workflow-gates` (P2), `quality` (P3), `ai-discipline` (P3)
- Workflow: `sdlc-feature`, `sdlc-bugfix`
- Skill: `sdlc-init`, `sdlc-brainstorm`, `sdlc-plan`, `sdlc-bd`, `sdlc-dd`, `sdlc-code`, `sdlc-test`, `sdlc-review`, `sdlc-doc-review`, `sdlc-debug`, `sdlc-prompt`
- Agent: `doc-reviewer`, `code-reviewer`
