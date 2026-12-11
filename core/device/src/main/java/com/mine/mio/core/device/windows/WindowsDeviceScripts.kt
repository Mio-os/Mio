package com.mine.mio.core.device.windows

/**
 * Windows 桌面操控内联 PowerShell + .NET Win32/UIAutomation 脚本集。
 * 所有脚本统一启用 `SetProcessDPIAware()`，保证截屏、UIA 控件矩形与鼠标点击均处于同一物理像素坐标系。
 */
internal object WindowsDeviceScripts {

    private const val DPI_AND_WIN32_HEADER = """
Add-Type -TypeDefinition @'
using System;
using System.Text;
using System.Runtime.InteropServices;

public static class MioWin32 {
    [DllImport("user32.dll")] public static extern bool SetProcessDpiAwarenessContext(IntPtr value);
    [DllImport("user32.dll")] public static extern bool SetProcessDPIAware();
    [DllImport("user32.dll")] public static extern int GetSystemMetrics(int nIndex);
    [DllImport("user32.dll")] public static extern bool SetCursorPos(int X, int Y);
    [DllImport("user32.dll")] public static extern void mouse_event(uint dwFlags, int dx, int dy, int dwData, UIntPtr dwExtraInfo);
    [DllImport("user32.dll")] public static extern void keybd_event(byte bVk, byte bScan, uint dwFlags, UIntPtr dwExtraInfo);
    [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow();
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] public static extern int GetWindowText(IntPtr hWnd, StringBuilder lpString, int nMaxCount);
    [DllImport("user32.dll")] public static extern uint GetWindowThreadProcessId(IntPtr hWnd, out uint lpdwProcessId);
    [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr hWnd);
    [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr hWnd, int nCmdShow);
}
'@
try {
    # DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2 = (IntPtr)(-4)，多屏异缩放坐标对齐；旧版系统自动回退 SetProcessDPIAware。
    if (-not [MioWin32]::SetProcessDpiAwarenessContext([IntPtr](-4))) {
        [MioWin32]::SetProcessDPIAware() | Out-Null
    }
} catch {
    [MioWin32]::SetProcessDPIAware() | Out-Null
}
"""

    val SCREENSHOT = DPI_AND_WIN32_HEADER + """
Add-Type -AssemblyName System.Drawing
${'$'}w = [MioWin32]::GetSystemMetrics(0)
${'$'}h = [MioWin32]::GetSystemMetrics(1)
if (${'$'}w -le 0 -or ${'$'}h -le 0) { throw "无法获取屏幕尺寸" }
${'$'}bmp = New-Object System.Drawing.Bitmap(${'$'}w, ${'$'}h)
try {
    ${'$'}g = [System.Drawing.Graphics]::FromImage(${'$'}bmp)
    try {
        ${'$'}g.CopyFromScreen(0, 0, 0, 0, ${'$'}bmp.Size)
    } finally { ${'$'}g.Dispose() }
    ${'$'}bmp.Save(${'$'}P.outPath, [System.Drawing.Imaging.ImageFormat]::Png)
} finally { ${'$'}bmp.Dispose() }
@{ width = ${'$'}w; height = ${'$'}h } | ConvertTo-Json -Compress
"""

    val FOREGROUND_APP = DPI_AND_WIN32_HEADER + """
${'$'}hwnd = [MioWin32]::GetForegroundWindow()
if (${'$'}hwnd -eq [IntPtr]::Zero) {
    @{ appId = ""; process = "-"; title = ""; pid = 0 } | ConvertTo-Json -Compress
    exit 0
}
${'$'}sb = New-Object System.Text.StringBuilder 512
[MioWin32]::GetWindowText(${'$'}hwnd, ${'$'}sb, 512) | Out-Null
[uint32]${'$'}procId = 0
[MioWin32]::GetWindowThreadProcessId(${'$'}hwnd, [ref]${'$'}procId) | Out-Null
${'$'}proc = Get-Process -Id ${'$'}procId -ErrorAction SilentlyContinue
@{
    appId = if (${'$'}proc) { ${'$'}proc.ProcessName } else { "" }
    process = if (${'$'}proc -and ${'$'}proc.Path) { ${'$'}proc.Path } elseif (${'$'}proc) { ${'$'}proc.ProcessName } else { "-" }
    title = ${'$'}sb.ToString()
    pid = [int]${'$'}procId
} | ConvertTo-Json -Compress
"""

    val LIST_APPS = """
${'$'}filter = [string]${'$'}P.filter
${'$'}limit = [int]${'$'}P.limit
if (${'$'}limit -le 0) { ${'$'}limit = 50 }
${'$'}items = Get-Process | Where-Object { ${'$'}_.MainWindowHandle -ne 0 -and -not [string]::IsNullOrWhiteSpace(${'$'}_.MainWindowTitle) } | ForEach-Object {
    [PSCustomObject]@{ label = ${'$'}_.MainWindowTitle; id = ${'$'}_.ProcessName }
}
if (-not [string]::IsNullOrWhiteSpace(${'$'}filter)) {
    ${'$'}items = ${'$'}items | Where-Object { ${'$'}_.label -like "*${'$'}filter*" -or ${'$'}_.id -like "*${'$'}filter*" }
}
${'$'}arr = @(${'$'}items | Select-Object -First ${'$'}limit)
ConvertTo-Json -InputObject ${'$'}arr -Compress
"""

    val GET_APP_INFO = """
${'$'}name = [string]${'$'}P.appId
${'$'}procs = @(Get-Process -Name ${'$'}name -ErrorAction SilentlyContinue)
if (${'$'}procs.Count -eq 0) {
    ${'$'}procs = @(Get-Process | Where-Object { ${'$'}_.ProcessName -like "*${'$'}name*" -or ${'$'}_.MainWindowTitle -like "*${'$'}name*" } | Select-Object -First 1)
}
if (${'$'}procs.Count -eq 0) {
    @{ found = ${'$'}false } | ConvertTo-Json -Compress
    exit 0
}
${'$'}p = ${'$'}procs[0]
${'$'}path = try { ${'$'}p.Path } catch { "-" }
@{
    found = ${'$'}true
    name = ${'$'}p.ProcessName
    pid = ${'$'}p.Id
    title = ${'$'}p.MainWindowTitle
    path = ${'$'}path
    responding = ${'$'}p.Responding
} | ConvertTo-Json -Compress
"""

    val LAUNCH_APP = DPI_AND_WIN32_HEADER + """
${'$'}target = [string]${'$'}P.appId
${'$'}existing = Get-Process | Where-Object {
    ${'$'}_.MainWindowHandle -ne 0 -and (${'$'}_.ProcessName -ieq ${'$'}target -or ${'$'}_.MainWindowTitle -like "*${'$'}target*")
} | Select-Object -First 1
if (${'$'}existing) {
    [MioWin32]::ShowWindow(${'$'}existing.MainWindowHandle, 9) | Out-Null
    [MioWin32]::SetForegroundWindow(${'$'}existing.MainWindowHandle) | Out-Null
    @{ mode = "activated"; name = ${'$'}existing.ProcessName; title = ${'$'}existing.MainWindowTitle } | ConvertTo-Json -Compress
    exit 0
}
Start-Process -FilePath ${'$'}target
@{ mode = "started"; name = ${'$'}target; title = "" } | ConvertTo-Json -Compress
"""

    val OPEN_URL = """
Start-Process -FilePath ([string]${'$'}P.url)
@{ ok = ${'$'}true } | ConvertTo-Json -Compress
"""

    val CLIPBOARD_GET = """
${'$'}txt = Get-Clipboard -Raw -ErrorAction SilentlyContinue
@{ text = if (${'$'}null -eq ${'$'}txt) { "" } else { [string]${'$'}txt }; empty = [string]::IsNullOrEmpty(${'$'}txt) } | ConvertTo-Json -Compress
"""

    val CLIPBOARD_SET = """
Set-Clipboard -Value ([string]${'$'}P.text)
@{ ok = ${'$'}true } | ConvertTo-Json -Compress
"""

    val TAP = DPI_AND_WIN32_HEADER + """
${'$'}x = [int]${'$'}P.x
${'$'}y = [int]${'$'}P.y
${'$'}w = [MioWin32]::GetSystemMetrics(0)
${'$'}h = [MioWin32]::GetSystemMetrics(1)
if (${'$'}x -lt 0 -or ${'$'}y -lt 0 -or ${'$'}x -ge ${'$'}w -or ${'$'}y -ge ${'$'}h) {
    throw "坐标 (${'$'}x, ${'$'}y) 超出屏幕范围 ${'$'}w x ${'$'}h"
}
[MioWin32]::SetCursorPos(${'$'}x, ${'$'}y) | Out-Null
Start-Sleep -Milliseconds 30
${'$'}btn = ([string]${'$'}P.button).ToLower()
${'$'}down = 0x0002; ${'$'}up = 0x0004
if (${'$'}btn -eq 'right') { ${'$'}down = 0x0008; ${'$'}up = 0x0010 }
elseif (${'$'}btn -eq 'middle') { ${'$'}down = 0x0020; ${'$'}up = 0x0040 }
${'$'}clicks = if (${'$'}P.doubleClick) { 2 } else { 1 }
for (${'$'}i = 0; ${'$'}i -lt ${'$'}clicks; ${'$'}i++) {
    [MioWin32]::mouse_event(${'$'}down, 0, 0, 0, [UIntPtr]::Zero)
    Start-Sleep -Milliseconds 25
    [MioWin32]::mouse_event(${'$'}up, 0, 0, 0, [UIntPtr]::Zero)
    if (${'$'}i + 1 -lt ${'$'}clicks) { Start-Sleep -Milliseconds 60 }
}
@{ ok = ${'$'}true } | ConvertTo-Json -Compress
"""

    val LONG_PRESS = DPI_AND_WIN32_HEADER + """
${'$'}x = [int]${'$'}P.x
${'$'}y = [int]${'$'}P.y
${'$'}dur = [Math]::Max(200, [Math]::Min(3000, [int]${'$'}P.durationMs))
[MioWin32]::SetCursorPos(${'$'}x, ${'$'}y) | Out-Null
Start-Sleep -Milliseconds 30
[MioWin32]::mouse_event(0x0002, 0, 0, 0, [UIntPtr]::Zero)
Start-Sleep -Milliseconds ${'$'}dur
[MioWin32]::mouse_event(0x0004, 0, 0, 0, [UIntPtr]::Zero)
@{ ok = ${'$'}true } | ConvertTo-Json -Compress
"""

    val SWIPE_OR_SCROLL = DPI_AND_WIN32_HEADER + """
${'$'}dir = ([string]${'$'}P.direction).ToLower()
${'$'}dist = [double]${'$'}P.distance
if (${'$'}dist -le 0) { ${'$'}dist = 0.5 }
${'$'}ticks = [Math]::Max(1, [Math]::Min(12, [int][Math]::Round(${'$'}dist * 6)))
${'$'}wheel = 120 * ${'$'}ticks
switch (${'$'}dir) {
    'up'    { [MioWin32]::mouse_event(0x0800, 0, 0, -${'$'}wheel, [UIntPtr]::Zero) }
    'down'  { [MioWin32]::mouse_event(0x0800, 0, 0, ${'$'}wheel, [UIntPtr]::Zero) }
    'left'  { [MioWin32]::mouse_event(0x1000, 0, 0, ${'$'}wheel, [UIntPtr]::Zero) }
    'right' { [MioWin32]::mouse_event(0x1000, 0, 0, -${'$'}wheel, [UIntPtr]::Zero) }
    default { throw "direction 只支持 up / down / left / right" }
}
@{ ok = ${'$'}true } | ConvertTo-Json -Compress
"""

    val SYSTEM_ACTION = DPI_AND_WIN32_HEADER + """
${'$'}vkMap = @{
    'ctrl'=0x11; 'control'=0x11; 'alt'=0x12; 'shift'=0x10; 'win'=0x5B; 'meta'=0x5B;
    'enter'=0x0D; 'return'=0x0D; 'esc'=0x1B; 'escape'=0x1B; 'tab'=0x09; 'space'=0x20;
    'backspace'=0x08; 'delete'=0x2E; 'del'=0x2E; 'up'=0x26; 'down'=0x28; 'left'=0x25; 'right'=0x27;
    'home'=0x24; 'end'=0x23; 'pgup'=0x21; 'pgdn'=0x22;
    'f1'=0x70; 'f2'=0x71; 'f3'=0x72; 'f4'=0x73; 'f5'=0x74; 'f6'=0x75;
    'f7'=0x76; 'f8'=0x77; 'f9'=0x78; 'f10'=0x79; 'f11'=0x7A; 'f12'=0x7B
}
function Resolve-Vk([string]${'$'}k) {
    ${'$'}kl = ${'$'}k.Trim().ToLower()
    if (${'$'}vkMap.ContainsKey(${'$'}kl)) { return [byte]${'$'}vkMap[${'$'}kl] }
    if (${'$'}kl.Length -eq 1) {
        ${'$'}c = [char]${'$'}kl.ToUpper()[0]
        if ((${'$'}c -ge 'A' -and ${'$'}c -le 'Z') -or (${'$'}c -ge '0' -and ${'$'}c -le '9')) { return [byte][int]${'$'}c }
    }
    throw "不支持的按键：${'$'}k"
}
${'$'}combo = [string]${'$'}P.hotkey
if ([string]::IsNullOrWhiteSpace(${'$'}combo)) {
    switch (([string]${'$'}P.action).ToLower()) {
        'home'          { ${'$'}combo = 'win+d' }
        'recents'       { ${'$'}combo = 'win+tab' }
        'back'          { ${'$'}combo = 'alt+left' }
        'notifications' { ${'$'}combo = 'win+n' }
        default         { throw "action 只支持 back / home / recents / notifications（或传 hotkey 组合键）" }
    }
}
${'$'}keys = @(${'$'}combo.Split('+') | ForEach-Object { Resolve-Vk ${'$'}_ })
foreach (${'$'}k in ${'$'}keys) { [MioWin32]::keybd_event(${'$'}k, 0, 0, [UIntPtr]::Zero); Start-Sleep -Milliseconds 15 }
[Array]::Reverse(${'$'}keys)
foreach (${'$'}k in ${'$'}keys) { [MioWin32]::keybd_event(${'$'}k, 0, 2, [UIntPtr]::Zero); Start-Sleep -Milliseconds 15 }
@{ ok = ${'$'}true; combo = ${'$'}combo } | ConvertTo-Json -Compress
"""

    val UIA_SCAN = DPI_AND_WIN32_HEADER + """
Add-Type -AssemblyName UIAutomationClient
Add-Type -AssemblyName UIAutomationTypes
${'$'}hwnd = [MioWin32]::GetForegroundWindow()
if (${'$'}hwnd -eq [IntPtr]::Zero) { throw "未找到前台窗口" }
${'$'}root = [System.Windows.Automation.AutomationElement]::FromHandle(${'$'}hwnd)
if (${'$'}null -eq ${'$'}root) { throw "无法读取前台窗口 UIA 控件树" }
${'$'}walker = [System.Windows.Automation.TreeWalker]::ControlViewWalker
${'$'}full = [bool]${'$'}P.full
${'$'}maxNodes = if (${'$'}full) { 260 } else { 140 }
${'$'}maxDepth = 8
${'$'}results = New-Object System.Collections.ArrayList

function Walk-Node(${'$'}el, [int]${'$'}depth) {
    if (${'$'}null -eq ${'$'}el -or ${'$'}depth -gt ${'$'}maxDepth -or ${'$'}results.Count -ge ${'$'}maxNodes) { return }
    try {
        ${'$'}cur = ${'$'}el.Current
        if (-not ${'$'}cur.IsOffscreen) {
            ${'$'}rect = ${'$'}cur.BoundingRectangle
            if (-not [double]::IsInfinity(${'$'}rect.Width) -and ${'$'}rect.Width -gt 0 -and ${'$'}rect.Height -gt 0) {
                ${'$'}name = [string]${'$'}cur.Name
                ${'$'}aid = [string]${'$'}cur.AutomationId
                ${'$'}ct = ${'$'}cur.ControlType.ProgrammaticName -replace '^ControlType\.', ''
                ${'$'}clickable = ${'$'}ct -in @('Button','Hyperlink','MenuItem','TabItem','ListItem','TreeItem','CheckBox','RadioButton','SplitButton','ComboBox')
                ${'$'}editable = ${'$'}ct -in @('Edit','Document')
                ${'$'}scrollable = ${'$'}ct -in @('List','Tree','Document','Pane','DataGrid')
                if (${'$'}full -or -not [string]::IsNullOrWhiteSpace(${'$'}name) -or -not [string]::IsNullOrWhiteSpace(${'$'}aid) -or ${'$'}clickable -or ${'$'}editable) {
                    [void]${'$'}results.Add([PSCustomObject]@{
                        depth = ${'$'}depth
                        text = ${'$'}name
                        id = ${'$'}aid
                        desc = ${'$'}ct
                        l = [int][Math]::Round(${'$'}rect.Left)
                        t = [int][Math]::Round(${'$'}rect.Top)
                        r = [int][Math]::Round(${'$'}rect.Right)
                        b = [int][Math]::Round(${'$'}rect.Bottom)
                        clickable = ${'$'}clickable
                        editable = ${'$'}editable
                        scrollable = ${'$'}scrollable
                    })
                }
            }
        }
        ${'$'}child = ${'$'}walker.GetFirstChild(${'$'}el)
        while (${'$'}null -ne ${'$'}child -and ${'$'}results.Count -lt ${'$'}maxNodes) {
            Walk-Node ${'$'}child (${'$'}depth + 1)
            ${'$'}child = ${'$'}walker.GetNextSibling(${'$'}child)
        }
    } catch {}
}
Walk-Node ${'$'}root 0
ConvertTo-Json -InputObject @(${'$'}results) -Compress
"""

    val UIA_INPUT_TEXT = DPI_AND_WIN32_HEADER + """
Add-Type -AssemblyName UIAutomationClient
Add-Type -AssemblyName UIAutomationTypes
${'$'}txt = [string]${'$'}P.text
${'$'}done = ${'$'}false
try {
    ${'$'}focused = [System.Windows.Automation.AutomationElement]::FocusedElement
    if (${'$'}null -ne ${'$'}focused) {
        ${'$'}vp = ${'$'}null
        if (${'$'}focused.TryGetCurrentPattern([System.Windows.Automation.ValuePattern]::Pattern, [ref]${'$'}vp)) {
            if (-not ${'$'}vp.Current.IsReadOnly) {
                ${'$'}vp.SetValue(${'$'}txt)
                ${'$'}done = ${'$'}true
            }
        }
    }
} catch {}
if (-not ${'$'}done) {
    ${'$'}prevClip = Get-Clipboard -Raw -ErrorAction SilentlyContinue
    try {
        Set-Clipboard -Value ${'$'}txt
        Start-Sleep -Milliseconds 40
        [MioWin32]::keybd_event(0x11, 0, 0, [UIntPtr]::Zero)
        [MioWin32]::keybd_event(0x56, 0, 0, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds 25
        [MioWin32]::keybd_event(0x56, 0, 2, [UIntPtr]::Zero)
        [MioWin32]::keybd_event(0x11, 0, 2, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds 80
    } finally {
        if (${'$'}null -ne ${'$'}prevClip) {
            try { Set-Clipboard -Value ([string]${'$'}prevClip) } catch {}
        }
    }
}
@{ ok = ${'$'}true; method = if (${'$'}done) { "uia_value" } else { "clipboard_paste" } } | ConvertTo-Json -Compress
"""
}
