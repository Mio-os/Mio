param(
    [ValidateSet('Repro', 'Baseline')][string]$Mode = 'Repro'
)

$ErrorActionPreference = 'Stop'
$repoRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../../..'))
$suite = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'suite.json') -Raw | ConvertFrom-Json
$runStamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$resultRoot = Join-Path $repoRoot "out/agent-logic-audit/$runStamp-$Mode"
New-Item -ItemType Directory -Path $resultRoot -Force | Out-Null
$tasks = if ($Mode -eq 'Repro') { @($suite.reproductions.task | Sort-Object -Unique) }
else { @($suite.baselineTasks) }
$arguments = @('--offline', '--continue', '--console=plain', '--max-workers=4', '--no-configuration-cache',
    '-I', (Join-Path $PSScriptRoot 'audit.init.gradle'),
    "-PagentAuditMode=$Mode", "-PagentAuditOutput=$resultRoot") + $tasks
if ($Mode -eq 'Baseline') { $arguments += @(':app:compileDebugKotlin', 'lineGate', 'agentBoundaryGate') }

Push-Location $repoRoot
try {
    & .\gradlew.bat @arguments 2>&1 | Tee-Object -FilePath (Join-Path $resultRoot 'gradle.log')
    $gradleExit = $LASTEXITCODE
    if ($Mode -eq 'Repro') {
        foreach ($script in $suite.nodeReproductions) {
            $nodeLog = Join-Path $resultRoot ([IO.Path]::GetFileNameWithoutExtension($script) + '.jsonl')
            & node (Join-Path $PSScriptRoot $script) 2>&1 | Tee-Object -FilePath $nodeLog
            if ($LASTEXITCODE -ne 0) { $gradleExit = 1 }
        }
    }
    $summary = foreach ($item in Get-ChildItem -LiteralPath $resultRoot -Filter 'summary.json' -Recurse) {
        Get-Content -LiteralPath $item.FullName -Raw | ConvertFrom-Json
    }
    @($summary) | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath (Join-Path $resultRoot 'summary.json') -Encoding utf8
    Write-Output "Audit results: $resultRoot"
    exit $gradleExit
} finally {
    Pop-Location
}
