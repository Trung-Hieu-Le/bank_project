// PreToolUse hook (Write|Edit|MultiEdit): chặn ghi secret vào file.
// Đọc JSON từ stdin. Exit 2 + stderr = chặn và báo cho model.
// Cho qua một dòng bằng comment: guard:allow-secret
import { readFileSync } from 'node:fs';

let input = {};
try {
  // PowerShell có thể chèn BOM vào đầu stdin: bỏ đi trước khi parse.
  input = JSON.parse(readFileSync(0, 'utf8').replace(/^﻿/, '') || '{}');
} catch (e) {
  // Fail-closed: không đọc được input thì không thể kiểm tra secret.
  process.stderr.write(`BỊ CHẶN: hook guard-secrets không parse được input (${e.message}).\n`);
  process.exit(2);
}

const ti = input.tool_input || {};
const filePath = String(ti.file_path || ti.path || '');
const chunks = [];
if (typeof ti.content === 'string') chunks.push(ti.content);
if (typeof ti.new_string === 'string') chunks.push(ti.new_string);
if (Array.isArray(ti.edits)) for (const e of ti.edits) if (e && typeof e.new_string === 'string') chunks.push(e.new_string);
const text = chunks.join('\n');
if (!text) process.exit(0);

// File mẫu và tài liệu quy tắc được phép chứa placeholder.
const norm = filePath.replace(/\\/g, '/');
if (/\.env\.example$/i.test(norm) || /\/\.claude\/(rules|hooks)\//.test(norm)) process.exit(0);

const PLACEHOLDER = /(\$\{|\$[A-Z_]+|<[^>]*>|CHANGE_?ME|YOUR_|your[-_]|xxx+|example|placeholder|changeit|\*{3,}|process\.env|System\.getenv|@Value|getenv|env\()/i;

const rules = [
  { name: 'private key', re: /-----BEGIN (?:RSA |EC |DSA |OPENSSH |ENCRYPTED |PGP )?PRIVATE KEY(?: BLOCK)?-----/ },
  { name: 'AWS access key', re: /\b(?:AKIA|ASIA)[0-9A-Z]{16}\b/ },
  { name: 'JWT', re: /\beyJ[A-Za-z0-9_-]{10,}\.eyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}/ },
  { name: 'GitHub/Slack/Stripe token', re: /\b(?:gh[pousr]_[A-Za-z0-9]{30,}|xox[baprs]-[A-Za-z0-9-]{10,}|sk_(?:live|test)_[A-Za-z0-9]{16,})\b/ },
  { name: 'connection string có mật khẩu', re: /\b(?:jdbc:[a-z0-9:]+|mongodb(?:\+srv)?|postgres(?:ql)?|mysql|redis|amqp|kafka):\/\/[^\s"'@\/:]+:[^\s"'@\/]+@/i },
  // gán giá trị literal dạng "password": "abc123" / password = "abc123"
  { name: 'literal secret (có nháy)', re: /\b(?:pass(?:word|wd)?|pwd|secret|api[_-]?key|access[_-]?key|private[_-]?key|token|client[_-]?secret)["']?\s*[:=]\s*["'][^"'\s]{6,}["']/i },
  // dạng .env / .properties / .yml không nháy: KEY=value
  { name: 'literal secret (properties/env/yaml)', re: /^\s*[A-Za-z0-9_.\-]*(?:pass(?:word|wd)?|secret|api[_-]?key|access[_-]?key|private[_-]?key|token)[A-Za-z0-9_.\-]*\s*[:=]\s*[^\s"'#]{6,}\s*$/im, onlyExt: /\.(env|properties|ya?ml|conf|ini|toml|sh|ps1|bat|cmd)$|(^|\/)(Dockerfile|docker-compose[^/]*)$/i },
];

const findings = [];
const lines = text.split(/\r?\n/);
for (const line of lines) {
  if (/guard:allow-secret/.test(line)) continue;
  for (const r of rules) {
    if (r.onlyExt && !r.onlyExt.test(norm)) continue;
    const m = line.match(r.re);
    if (!m) continue;
    if (r.name.startsWith('literal') || r.name.startsWith('connection')) {
      if (PLACEHOLDER.test(line)) continue;
    }
    findings.push(`- ${r.name}: ${line.trim().slice(0, 60)}${line.trim().length > 60 ? '…' : ''}`);
  }
}

if (findings.length) {
  process.stderr.write(
    `BỊ CHẶN: nội dung ghi vào ${filePath || '(file)'} có vẻ chứa secret:\n${findings.slice(0, 5).join('\n')}\n\n` +
    `Cách xử lý: đưa giá trị sang biến môi trường (ví dụ \${DB_PASSWORD} hoặc System.getenv), ` +
    `thêm tên biến với placeholder vào .env.example, KHÔNG hardcode. ` +
    `Nếu là dữ liệu giả trong test, thêm comment guard:allow-secret trên dòng đó. Xem .claude/rules/secrets.md.\n`
  );
  process.exit(2);
}
process.exit(0);
