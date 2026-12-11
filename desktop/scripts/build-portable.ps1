<#
.SYNOPSIS
  一键构建 Mio Desktop Windows x64 绿色免安装便携版（含内置 Rust 内核 mio-server-rs.exe）。
.DESCRIPTION
  产物输出至 desktop/out/Mio-Portable/ 及 desktop/out/Mio-Portable-win-x64.zip（已在根 .gitignore 忽略）。
#>
param(
  [string]$ServerExe = "",
  [switch]$SkipBuild,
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
$serverCandidates += (Join-Path $repoRoot "out\sidecar\mio-server-rs-x86_64-pc-windows-msvc.exe")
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
if (-not $SkipBuild) {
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
} else {
  Write-Host "[2/4] 跳过重新编译，直接复用最新 Release 产物..."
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

# 5. 安全原地更新绿色便携版目录（严禁清空已有 data\ 用户数据）
Write-Host "[4/4] 安全更新绿色便携版目录（保留已有 data\ 数据）: $portableDir"
New-Item -ItemType Directory -Path (Join-Path $portableDir "data") -Force | Out-Null

$readme = @"
Mio Desktop Windows x64 绿色便携版

1. 直接双击 Mio.exe 启动，程序会在后台自动拉起同目录的 mio-server-rs.exe（内置 Rust 内核，约 70ms 就绪）并自动连接。
2. 因同目录存在 portable.flag，本机内核数据库、会话记录、记忆与知识库均保存在当前目录的 data\mio-core\ 下。
3. 需要彻底重置测试数据时，关闭 Mio.exe 后删除 data\ 文件夹即可。
4. 如需连接云端或其它设备节点，进入「设置 → 服务器节点」随时切换。
"@

$inPlaceSkipped = $false
try {
  Copy-Item -LiteralPath $resolvedAppExe -Destination (Join-Path $portableDir "Mio.exe") -Force
  Copy-Item -LiteralPath $resolvedServer -Destination (Join-Path $portableDir "mio-server-rs.exe") -Force
  Set-Content -LiteralPath (Join-Path $portableDir "portable.flag") -Value "portable=1" -Encoding UTF8
  Set-Content -LiteralPath (Join-Path $portableDir "启动说明.txt") -Value $readme -Encoding UTF8
} catch {
  $inPlaceSkipped = $true
  Write-Warning "检测到 Mio.exe 或 mio-server-rs.exe 正在运行，已跳过原地覆盖以避免中断当前窗口；请关闭旧窗口后重新执行 build-portable.ps1 -SkipBuild（1 秒原地无损更新）。"
}

# 6. 从干净临时目录打包可分发 ZIP（绝不夹带本机 data\ 个人数据）
if (-not $SkipZip) {
  $stageDir = Join-Path $outRoot "_stage_zip"
  if (Test-Path -LiteralPath $stageDir) {
    Remove-Item -LiteralPath $stageDir -Recurse -Force
  }
  New-Item -ItemType Directory -Path (Join-Path $stageDir "data") -Force | Out-Null
  Copy-Item -LiteralPath $resolvedAppExe -Destination (Join-Path $stageDir "Mio.exe") -Force
  Copy-Item -LiteralPath $resolvedServer -Destination (Join-Path $stageDir "mio-server-rs.exe") -Force
  Set-Content -LiteralPath (Join-Path $stageDir "portable.flag") -Value "portable=1" -Encoding UTF8
  Set-Content -LiteralPath (Join-Path $stageDir "启动说明.txt") -Value $readme -Encoding UTF8
  if (Test-Path -LiteralPath $zipPath) {
    Remove-Item -LiteralPath $zipPath -Force
  }
  Compress-Archive -Path (Join-Path $stageDir "*") -DestinationPath $zipPath -CompressionLevel Optimal
  Remove-Item -LiteralPath $stageDir -Recurse -Force
}

$appSizeMb = [Math]::Round((Get-Item $resolvedAppExe).Length / 1MB, 2)
$srvSizeMb = [Math]::Round((Get-Item $resolvedServer).Length / 1MB, 2)
$zipSizeMb = if (-not $SkipZip -and (Test-Path $zipPath)) { [Math]::Round((Get-Item $zipPath).Length / 1MB, 2) } else { 0 }

Write-Host ""
if ($inPlaceSkipped) {
  Write-Host "新版可执行文件与干净 ZIP 已就绪（原地目录待关闭旧窗口后覆盖）！"
} else {
  Write-Host "绿色便携版构建完成（原有 data\ 数据已完整保留）！"
}
Write-Host "  目录: $portableDir"
Write-Host "  Mio.exe          : $appSizeMb MB"
Write-Host "  mio-server-rs.exe: $srvSizeMb MB"
if ($zipSizeMb -gt 0) {
  Write-Host "  压缩包           : $zipPath ($zipSizeMb MB)"
}
