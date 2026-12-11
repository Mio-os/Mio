<#
.SYNOPSIS
    一键构建最新 Release 版 `mio-server-rs` 并按 Tauri 2 Sidecar 命名规范输出到指定目录。
.DESCRIPTION
    默认输出到仓库根目录下的 `out/sidecar/mio-server-rs-<target-triple>.exe`（已被 .gitignore 排除）。
    若桌面端需要同步挂载，可传入 `-OutDir "D:\Mine\MineChat\desktop\src-tauri\binaries"`。
.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File .\core-rs\scripts\build-sidecar.ps1
.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File .\core-rs\scripts\build-sidecar.ps1 -OutDir "D:\Mine\MineChat\desktop\src-tauri\binaries"
#>
param(
    [string]$OutDir = ""
)

$ErrorActionPreference = "Stop"

# 若当前终端未将 Rust 工具链加入 PATH，自动按本机 CodeEnv 约定补齐
if (-not (Get-Command cargo -ErrorAction SilentlyContinue)) {
    if (Test-Path "D:\CodeEnv\cargo\bin\cargo.exe") {
        $env:CARGO_HOME = "D:\CodeEnv\cargo"
        $env:RUSTUP_HOME = "D:\CodeEnv\rustup"
        $env:PATH = "D:\CodeEnv\cargo\bin;$env:PATH"
    } else {
        throw "未找到 cargo，请确认 Rust 工具链已安装并在 PATH 中。"
    }
}

$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path
$CoreRsDir = Join-Path $RepoRoot "core-rs"
if ([string]::IsNullOrWhiteSpace($OutDir)) {
    $OutDir = Join-Path $RepoRoot "out\sidecar"
}

$HostLine = (& rustc -vV | Select-String "^host:\s+(.+)$")
if (-not $HostLine) {
    throw "无法通过 rustc -vV 解析本机 target triple。"
}
$Triple = $HostLine.Matches[0].Groups[1].Value.Trim()
$ExeExt = if ($Triple -like "*windows*") { ".exe" } else { "" }

Write-Host "[build-sidecar] Target triple : $Triple"
Write-Host "[build-sidecar] Building Release mio-server-rs..."

Push-Location $CoreRsDir
try {
    & cargo build --release --bin mio-server-rs
    if ($LASTEXITCODE -ne 0) {
        throw "cargo build --release --bin mio-server-rs 失败 (exit=$LASTEXITCODE)"
    }
    $MetadataJson = (& cargo metadata --no-deps --format-version 1 | Out-String)
    $TargetDir = ($MetadataJson | ConvertFrom-Json).target_directory
} finally {
    Pop-Location
}

$BuiltBin = Join-Path $TargetDir "release\mio-server-rs$ExeExt"
if (-not (Test-Path $BuiltBin)) {
    throw "未找到编译产物: $BuiltBin"
}

New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
$SidecarName = "mio-server-rs-$Triple$ExeExt"
$DestBin = Join-Path $OutDir $SidecarName
Copy-Item -Force $BuiltBin $DestBin

$Item = Get-Item $DestBin
$SizeMb = [Math]::Round($Item.Length / 1MB, 2)
$Hash = (Get-FileHash -Algorithm SHA256 $DestBin).Hash.ToLowerInvariant()

Write-Host ""
Write-Host "[build-sidecar] Ready!"
Write-Host "  Output : $DestBin"
Write-Host "  Size   : $SizeMb MB ($($Item.Length) bytes)"
Write-Host "  SHA256 : $Hash"
Write-Host "  Launch : `"$DestBin`" --host 127.0.0.1 --port 0 --token <rand32> --data-dir <dir> --ready-json"
