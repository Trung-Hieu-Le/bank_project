# Wrapper chạy hook Node trên Windows khi `node` không có trong PATH của tiến trình hook.
# Dùng: powershell -NoProfile -ExecutionPolicy Bypass -File .claude/hooks/run-node.ps1 <script.mjs> [-FailClosed]
# stdin (JSON của hook) được chuyển nguyên cho node. Exit code của node được giữ nguyên.
param(
  [Parameter(Mandatory = $true, Position = 0)][string]$Script,
  [switch]$FailClosed
)

$stdin = [Console]::In.ReadToEnd()

$node = (Get-Command node -ErrorAction SilentlyContinue).Source
if (-not $node) {
  $env:Path = [Environment]::GetEnvironmentVariable('Path', 'Machine') + ';' + [Environment]::GetEnvironmentVariable('Path', 'User')
  $node = (Get-Command node -ErrorAction SilentlyContinue).Source
}
if (-not $node -and (Test-Path 'C:\Program Files\nodejs\node.exe')) { $node = 'C:\Program Files\nodejs\node.exe' }

if (-not $node) {
  if ($FailClosed) {
    [Console]::Error.WriteLine("BỊ CHẶN: không tìm thấy Node.js nên hook bảo vệ secret không chạy được. Cài Node hoặc thêm vào PATH.")
    exit 2
  }
  exit 0
}

$scriptPath = Join-Path $PSScriptRoot $Script
$stdin | & $node $scriptPath
exit $LASTEXITCODE
