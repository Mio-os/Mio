<#
.SYNOPSIS
  一键发布 Mio 安装包到 mio.minestars.cn（Cloudflare R2 mio-releases）。
.EXAMPLE
  .\website\scripts\publish-release.ps1
  .\website\scripts\publish-release.ps1 -RebuildWindows -Notes "优化流式渲染;升级内置 Rust 内核"
#>
param(
  [string]$SiteUrl = "https://mio.minestars.cn",
  [string]$ApkPath = "",
  [string]$WinZipPath = "",
  [string]$Notes = "",
  [switch]$AndroidOnly,
  [switch]$WindowsOnly,
  [switch]$RebuildWindows,
  [switch]$DryRun
)

$ErrorActionPreference = "Stop"
$websiteDir = Split-Path -Parent $PSScriptRoot
$repoRoot = Split-Path -Parent $websiteDir

if ($RebuildWindows -and -not $AndroidOnly) {
  Write-Host "[1/2] 正在重新构建 Windows 绿色便携版..."
  & (Join-Path $repoRoot "desktop\scripts\build-portable.ps1")
  if ($LASTEXITCODE -ne 0) {
    throw "Windows 便携版构建失败（退出码 $LASTEXITCODE）"
  }
}

$argsList = @(
  (Join-Path $PSScriptRoot "publish-release.mjs"),
  "--site", $SiteUrl
)
if ($ApkPath) { $argsList += @("--apk", $ApkPath) }
if ($WinZipPath) { $argsList += @("--win-zip", $WinZipPath) }
if ($Notes) { $argsList += @("--notes", $Notes) }
if ($AndroidOnly) { $argsList += "--android-only" }
if ($WindowsOnly) { $argsList += "--windows-only" }
if ($DryRun) { $argsList += "--dry-run" }

Write-Host "[2/2] 正在发布安装包并同步版本清单..."
& node @argsList
if ($LASTEXITCODE -ne 0) {
  throw "发布脚本退出失败（退出码 $LASTEXITCODE）"
}
