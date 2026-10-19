# 解析 dumpsys gfxinfo framestats 逐帧相位（PerformTraversals 含窗口 relayout）
param()
$raw = adb shell dumpsys gfxinfo com.mine.minechat framestats
$lines = $raw | Where-Object { $_ -match "^[01]," } | ForEach-Object { ($_ -replace "^\s+", "") -split "," }
$rows = @()
foreach ($c in $lines) {
    if ($c.Count -ge 14 -and $c[0] -eq "0") {
        $pt = ([long]$c[8] - [long]$c[7]) / 1000000.0
        $draw = ([long]$c[12] - [long]$c[8]) / 1000000.0
        if ($pt -gt 0 -and $draw -gt 0) { $rows += [pscustomobject]@{ PT = [math]::Round($pt, 1); Draw = [math]::Round($draw, 1) } }
    }
}
"样本: $($rows.Count) 帧"
if ($rows.Count -gt 0) {
    $ptSorted = $rows.PT | Sort-Object
    $drawSorted = $rows.Draw | Sort-Object
    "PT(遍历/含relayout) p50=$($ptSorted[[int]($rows.Count*0.5)])ms p90=$($ptSorted[[int]($rows.Count*0.9)])ms max=$(($rows.PT | Measure-Object -Maximum).Maximum)ms"
    "Draw(绘制) p50=$($drawSorted[[int]($rows.Count*0.5)])ms p90=$($drawSorted[[int]($rows.Count*0.9)])ms max=$(($rows.Draw | Measure-Object -Maximum).Maximum)ms"
    "--- PT 最重 12 帧 ---"
    $rows | Sort-Object PT -Descending | Select-Object -First 12 | ForEach-Object { "PT=$($_.PT)ms  Draw=$($_.Draw)ms" }
}
