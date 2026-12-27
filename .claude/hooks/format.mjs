// PostToolUse hook (Write|Edit|MultiEdit): format file vừa sửa nếu project có formatter.
// Không bao giờ làm hỏng luồng: lỗi/thiếu công cụ thì bỏ qua (exit 0).
import { readFileSync, existsSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { resolve, extname, join } from 'node:path';

let input = {};
try {
  input = JSON.parse(readFileSync(0, 'utf8').replace(/^﻿/, '') || '{}');
} catch {
  process.exit(0);
}

const file = String((input.tool_input || {}).file_path || '');
if (!file || !existsSync(file)) process.exit(0);
const ext = extname(file).toLowerCase();
const root = process.cwd();

function run(cmd, args, cwd) {
  spawnSync(cmd, args, { cwd, stdio: 'ignore', shell: process.platform === 'win32', timeout: 60000 });
}

// Frontend: dùng prettier nếu đã cài trong frontend/node_modules
if (['.ts', '.tsx', '.js', '.mjs', '.vue', '.json', '.css', '.scss', '.html'].includes(ext)) {
  const feDir = resolve(root, 'frontend');
  const prettier = join(feDir, 'node_modules', '.bin', process.platform === 'win32' ? 'prettier.cmd' : 'prettier');
  if (file.replace(/\\/g, '/').includes('/frontend/') && existsSync(prettier)) run(prettier, ['--write', file], feDir);
}

// Backend Java: dùng spotless nếu parent pom khai báo spotless-maven-plugin
if (ext === '.java') {
  const pom = resolve(root, 'backend', 'pom.xml');
  if (existsSync(pom) && /spotless-maven-plugin/.test(readFileSync(pom, 'utf8'))) {
    run('mvn', ['-q', '-f', pom, 'spotless:apply', `-DspotlessFiles=${file.replace(/\\/g, '/')}`], root);
  }
}
process.exit(0);
