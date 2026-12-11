<#
.SYNOPSIS
  一键构建 Mio Desktop Windows x64 绿色免安装便携版（含内置 Rust 内核 mio-server-rs.exe）。
.DESCRIPTION
  产物输出至 desktop/out/Mio-Portable/ 及 desktop/out/Mio-Portable-win-x64.zip（已在根 .gitignore 忽略）。
#>
param(
  [string]$ServerExe = "",
  [switch]$SkipZip
)

$ErrorActionPreference = "Stop"

$desktopDir = Split-Path -Parent $PSScriptRoot
$repoRoot = Split-Path -Parent $desktopDir
$outRoot = Join-Path $desktopDir "out"
$portableDir = Join-Path $outRoot "Mio-Portable"
$zipPath = Join-Path $outRoot "Mio-Portable-win-x64.zip"

# 1. 配置 Rust 工具链路径（遵循本机 D:\CodeEnv / D:\CodeCache 规范）
if (-not $env:RUSTUP_HOME -and (Test-Path "D:\CodeEnv\Rust")) {
  $env:RUSTUP_HOME = "D:\CodeEnv\Rust"
}
if (-not $env:CARGO_HOME -and (Test-Path "D:\CodeCache\cargo")) {
  $env:CARGO_HOME = "D:\CodeCache\cargo"
}
if ($env:CARGO_HOME -and (Test-Path (Join-Path $env:CARGO_HOME "bin"))) {
  $cargoBin = Join-Path $env:CARGO_HOME "bin"
  if ($env:PATH -notlike "*$cargoBin*") {
    $env:PATH = "$cargoBin;$env:PATH"
  }
}

# 2. 定位最新 Release 版 mio-server-rs.exe
$serverCandidates = @()
if ($ServerExe) { $serverCandidates += $ServerExe }
if ($env:CARGO_TARGET_DIR) {
  $serverCandidates += (Join-Path $env:CARGO_TARGET_DIR "release\mio-server-rs.exe")
  $serverCandidates += (Join-Path $env:CARGO_TARGET_DIR "core-rs\release\mio-server-rs.exe")
}
$serverCandidates += "D:\CodeCache\target\release\mio-server-rs.exe"
$serverCandidates += (Join-Path $repoRoot "core-rs\target\release\mio-server-rs.exe")
$serverCandidates += (Join-Path $desktopDir "src-tauri\binaries\mio-server-rs-x86_64-pc-windows-msvc.exe")
$serverCandidates += (Join-Path $desktopDir "src-tauri\binaries\mio-server-rs.exe")

$resolvedServer = $null
foreach ($c in $serverCandidates) {
  if ($c -and (Test-Path -LiteralPath $c -PathType Leaf)) {
    $resolvedServer = (Resolve-Path -LiteralPath $c).Path
    break
  }
}
if (-not $resolvedServer) {
  throw "未找到 Release 版 mio-server-rs.exe，请先在 core-rs 下执行 cargo build --release -p mio-server，或通过 -ServerExe 指定路径。"
}
Write-Host "[1/4] 命中 Rust 内核: $resolvedServer"

# 3. 构建 Tauri 2 Release 可执行文件（内嵌 dist/ 前端静态资源，不打安装包）
Write-Host "[2/4] 构建前端与 Tauri 2 Windows x64 Release 可执行文件..."
Push-Location $desktopDir
try {
  & pnpm.cmd tauri build --no-bundle
  if ($LASTEXITCODE -ne 0) {
    throw "pnpm.cmd tauri build --no-bundle 失败（退出码 $LASTEXITCODE）"
  }
} finally {
  Pop-Location
}

# 4. 查找编译产出的 mio-desktop.exe
$exeCandidates = @()
if ($env:CARGO_TARGET_DIR) {
  $exeCandidates += (Join-Path $env:CARGO_TARGET_DIR "release\mio-desktop.exe")
}
$exeCandidates += "D:\CodeCache\target\release\mio-desktop.exe"
$exeCandidates += (Join-Path $desktopDir "src-tauri\target\release\mio-desktop.exe")

$resolvedAppExe = $null
foreach ($c in $exeCandidates) {
  if ($c -and (Test-Path -LiteralPath $c -PathType Leaf)) {
    $resolvedAppExe = (Resolve-Path -LiteralPath $c).Path
    break
  }
}
if (-not $resolvedAppExe) {
  throw "未找到编译后的 mio-desktop.exe，请检查 CARGO_TARGET_DIR。"
}
Write-Host "[3/4] 命中桌面主程序: $resolvedAppExe"

# 5. 组装绿色便携版目录
Write-Host "[4/4] 组装绿色便携版目录: $portableDir"
if (Test-Path -LiteralPath $portableDir) {
  Remove-Item -LiteralPath $portableDir -Recurse -Force
}
New-Item -ItemType Directory -Path (Join-Path $portableDir "data") -Force | Out-Null

Copy-Item -LiteralPath $resolvedAppExe -Destination (Join-Path $portableDir "Mio.exe") -Force
Copy-Item -LiteralPath $resolvedServer -Destination (Join-Path $portableDir "mio-server-rs.exe") -Force
Set-Content -LiteralPath (Join-Path $portableDir "portable.flag") -Value "portable=1" -Encoding UTF8

$readme = @"
Mio Desktop Windows x64 绿色便携版

1. 直接双击 Mio.exe 启动，程序会在后台自动拉起同目录的 mio-server-rs.exe（内置 Rust 内核，约 70ms 就绪）并自动连接。
2. 因同目录存在 portable.flag，本机内核数据库、会话记录、记忆与知识库均保存在当前目录的 data\mio-core\ 下。
3. 需要彻底重置测试数据时，关闭 Mio.exe 后删除 data\ 文件夹即可。
4. 如需连接云端或其它设备节点，进入「设置 → 服务器节点」随时切换。
"@
Set-Content -LiteralPath (Join-Path $portableDir "启动说明.txt") -Value $readme -Encoding UTF8

if (-not $SkipZip) {
  if (Test-Path -LiteralPath $zipPath) {
    Remove-Item -LiteralPath $zipPath -Force
  }
  Compress-Archive -Path (Join-Path $portableDir "*") -DestinationPath $zipPath -CompressionLevel Optimal
}

$appSizeMb = [Math]::Round((Get-Item (Join-Path $portableDir "Mio.exe")).Length / 1MB, 2)
$srvSizeMb = [Math]::Round((Get-Item (Join-Path $portableDir "mio-server-rs.exe")).Length / 1MB, 2)
$zipSizeMb = if (-not $SkipZip -and (Test-Path $zipPath)) { [Math]::Round((Get-Item $zipPath).Length / 1MB, 2) } else { 0 }

Write-Host ""
Write-Host "绿色便携版构建完成！"
Write-Host "  目录: $portableDir"
Write-Host "  Mio.exe          : $appSizeMb MB"
Write-Host "  mio-server-rs.exe: $srvSizeMb MB"
if ($zipSizeMb -gt 0) {
  Write-Host "  压缩包           : $zipPath ($zipSizeMb MB)"
}
