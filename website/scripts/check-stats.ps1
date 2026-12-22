<#
.SYNOPSIS
查询 mio.minestars.cn 匿名下载统计（Cloudflare D1 `mio-site-stats`）。

.EXAMPLE
.\website\scripts\check-stats.ps1
.\website\scripts\check-stats.ps1 -Days 7
.\website\scripts\check-stats.ps1 -Json
#>
param(
  [int]$Days = 30,
  [string]$SiteUrl = "https://mio.minestars.cn",
  [switch]$Json
)

$ErrorActionPreference = "Stop"
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$nodeScript = Join-Path $scriptDir "check-stats.mjs"

$argsList = @($nodeScript, "--days", "$Days", "--site", $SiteUrl)
if ($Json) { $argsList += "--json" }

& node @argsList
if ($LASTEXITCODE -ne 0) {
  exit $LASTEXITCODE
}
