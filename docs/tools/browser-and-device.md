> **状态**：CANONICAL · **最后核对**：2026-12-21 · **覆盖范围**：12 件 `browser_*` 工具与 21 件 `device_*` 工具（共 33 件）的条件注册、动态 Schema、逐件逻辑与三端平台后端对照

# 浏览器自动化与设备操控工具（33 件）

本篇覆盖 `browser`（12 件）与 `device`（21 件）两组宿主机交互工具的完整契约与真实执行逻辑。

核心源码：[descriptors.rs](../../core-rs/crates/mio-tools/src/descriptors.rs) · [browser_tools.rs](../../core-rs/crates/mio-tools/src/browser_tools.rs) · [browser_action_tools.rs](../../core-rs/crates/mio-tools/src/browser_action_tools.rs) · [browser_locator.rs](../../core-rs/crates/mio-tools/src/browser_locator.rs) · [device_tools.rs](../../core-rs/crates/mio-tools/src/device_tools.rs) · [device_extra_tools.rs](../../core-rs/crates/mio-tools/src/device_extra_tools.rs) · [platform.rs](../../core-rs/crates/mio-tools/src/platform.rs)

---

## 一、共性契约、条件注册与动态 Schema 机制

### 1.1 按宿主机能力条件注册（无头节点不暴露）
- **`browser_*`（12 件，全有或全无）**：仅当 `platform.browser.is_some() && browser.is_available()` 时注册（Desktop 探测到 Chrome/Edge/Chromium 或外部 CDP URL；Android 经 JNI `browser/available` 探测），同时节点广播 `nodeCapabilities += "browser"`。
- **`device_*`（21 件，按 5 档子能力裁剪）**：仅当 `platform.device.is_some() && !caps.headless` 时注册（macOS/Linux 当前无默认设备后端，无头节点挂 **0 件**）：
  - **必挂（13 件）**：`get_current_app`、`tap`、`long_press`、`swipe`、`system_action`、`input_text`、`launch_app`、`wait_for`、`list_apps`、`get_app_info`、`open_url`、`clipboard_get`、`clipboard_set`。
  - **`supports_ui_tree`（+4 件）**：`dump_ui`、`find_element`、`click_element`、`scroll_to_element`。
  - **`supports_screenshot`（+1 件）**：`screenshot`。
  - **`supports_notifications`（+2 件，仅 Android）**：`read_notifications`、`read_toast`。
  - **`supports_adb_shell`（+1 件，仅 Android）**：`adb_shell`。
  - → **Windows 实际挂载 18 件**，**Android 实际挂载全量 21 件**，**无头节点 0 件**。

### 1.2 调度与超时共性
- 全部 33 件均为 `Tier = Deferred`、`Occupancy = ForegroundExclusive`、`mutates_workspace = false`、`invalidate_scopes = []`。
- 资源槽：`browser_*` 全部为 `ToolResourceLock::Browser`，`device_*` 全部为 `ToolResourceLock::Device`。在当前批执行器中，只要锁槽非 `None` 均为**全局串行独占屏障（永不并发）**。
- 外层超时：仅 **`browser_wait`** 为 `LongWait (330s)`；其余 32 件均为 `Default (120s)`。
- 未知入参防线：全部 33 件均走 `validate_known_args` 拒收未声明字段；其中 `browser_session`、`browser_tabs`、`browser_open`、`browser_wait`、`device_open_url` 还带 `#[serde(deny_unknown_fields)]` 双重校验。

### 1.3 `DeviceCapabilities` 动态 Schema 注入（4 处）
1. `device_dump_ui`：`via_adb` 字段仅在 `supports_adb_shell == true`（Android）时注入，Windows 传入会被 `validate_known_args` 直接拒收。
2. `device_tap`：`button` 与 `double_click` 仅在 `supports_right_click == true`（Windows）时注入。
3. `device_system_action`：`hotkey` 仅在 `supports_hotkeys == true`（Windows）时注入。
4. `device_screenshot` / `device_dump_ui`：描述文本动态注入当前 `platform_name`。

---

## 二、12 件 `browser_*` 工具逐件逻辑

### A. 生命周期与标签页（4 件，均为 `Write`）

| 工具名 | 必填 / 关键参数 | 内部执行逻辑与边界 |
|---|---|---|
| **`browser_session`** | `action*` (`start`/`status`/`close`), `url?`, `desktop?`, `reveal?=false` | `status` 严禁冷启动，返回 `{status,running,visible,desktopMode,backend,available,tabs}`；`start` 在 Desktop 无头转可见 (`reveal=true`) 时先优雅关闭再复用同一 `browser_profile` 拉起可见窗以保 Cookie；`close` 在托管模式先发 CDP `Browser.close`（1.2s）刷盘再清理进程树，外部 CDP 模式只关标签不杀外部浏览器。`url` 非空时过 `validate_http_url` |
| **`browser_tabs`** | `action*` (`list`/`new`/`switch`/`close`), `tab_id?`, `url?`, `desktop?` | `list` 不触发冷启动；`new` 在 Desktop 受 **`MAX_OPEN_TABS = 12`** 限制，先建 `about:blank` 再 `Page.navigate`；`switch` 先过 `validate_cdp_tab_id`（`[A-Za-z0-9_-]`，≤128B 防路径穿越）再 `/json/activate/{id}`；`close` 支持 `tab_id="all"` 清空全部标签，单标签关闭同步清理缓存 WebSocket |
| **`browser_open`** | `url*`, `new_tab?=false`, `desktop?`, `tab_id?` | `url` 严格过 `validate_http_url`；`new_tab=false` 导航时若缺 `tab_id` 且返回无可用标签错误则**自动回退开新标签**；`desktop=false` 先建 `about:blank` → 应用 390×844 移动视口与 `MOBILE_UA` → 再导航确保首包即为移动 UA；Desktop 导航后 `wait_page_settled`（最多 4s，每 100ms 轮询 `readyState !== 'loading'`）回读最终标题与 URL |
| **`browser_handoff`** | `reason*`, `kind?` (`login`/`captcha`/`payment`/`permission`/`other`) | 将页面移交人工接管（登录、验证码、支付等）。Desktop 若当前不可见则以原 `browser_profile` 重启并弹出可见窗口；Android 经 JNI 弹出可见 WebView 面板并置位 `manual_control` 人工接管锁（期间拒绝自动 `touch`） |

### B. 观察、深读与视觉截屏（3 件，均为 `Read`）

| 工具名 | 必填 / 关键参数 | 内部执行逻辑与边界 |
|---|---|---|
| **`browser_observe`** | `query?`, `kind?` (8 类交互角色), `region?`, `scope?` (`loaded`/`viewport`), `offset?=0`, `text_offset?=0`, `tab_id?` | 优先走 Android `native_observe`（隔离世界返回 `documentId:id` 控件引用）；Desktop 走 `build_observe_js`：扫 13 类可见交互选择器，每页硬限 **60 个控件**（含归一化 `0..1000` 中心坐标 `[cx,cy]`）、最多 **5 张表 × 8 行 × 8 列**、正文摘要每页 **1200 字**；`query` 命中 0 条时给出换词提示 |
| **`browser_read`** | `format?` (`markdown`/`html`/`text`), `selector?`, `slice?`, `script?`, `max_chars?=24000` (`500..80000`), `tab_id?` | 优先走 Android `native_read`（选择器未命中回退整页并标 `selector_fallback: true`）；Desktop 取 `selector`（未命中报错）或 `outerHTML`（失败回退 16k 纯文本 snapshot），经 HTML→Markdown（剥脚本/导航并屏蔽 `javascript:`/`vbscript:`/`data:` 链接）→ `slice`（`N` 或 `start-end`）→ `script`（`line:a-b` 或正则 ≤512B/256KB 防 ReDoS）→ `max_chars` 截断 |
| **`browser_screenshot`** | `grid?=false`, `numbers?=false`, `quality?` (`10..100`), `save_path?`, `tab_id?` | 显式 **`Exclusive`**。`save_path` 因属 `Read` 工具严格锁死在 `workspace_root` 相对安全路径（不走特权文件、不产生 `deliverables`）。Android 用原生叠层；Desktop 先武装 **`ScreenshotOverlayGuard`**（Drop 时异步 2s 清理 `#__mio_shot_overlay__`），再注入 0..1000 网格/≤80 交互编号徽章，截完无论成功/报错/取消必清理叠层。无 `save_path` 存临时目录最多保留 20 张，并将路径放入 **`model_images`** 自动回灌视觉模型 |

### C. 等待、语义交互、触控、脚本与 Cookie（5 件）

| 工具名 | Access / 超时 | 必填 / 关键参数 | 内部执行逻辑与边界 |
|---|---|---|---|
| **`browser_wait`** | `Read` · `Exclusive` · **`330s`** | `condition*` (`text_appear`/`text_disappear`/`selector_appear`/`selector_disappear`/`url_contains`/`ms`), `value?` (非 `ms` 必填), `timeout_ms?` (`50..15000`, 默认 `ms=1000`/其余 `5000`), `tab_id?` | 全程响应 `ctx.cancel`；Android 走 `native_wait`；Desktop 对非 `ms` 条件每 **250ms** 轮询 `eval_js` 直至返回 `"true"` 或超时报错 |
| **`browser_act`** | `Write` · `120s` | `action*` (11 种：`click`/`fill`/`select`/`clear`/`hover`/`press_key`/`scroll`/`scroll_to`/`back`/`forward`/`reload`), `locator?` (`by`: `role`/`text`/`label`/`placeholder`/`css`, `value`, `role`, `exact`, `index`, `within`), `target?`, `value?`, `direction?`, `wait_text?`, `tab_id?` | 优先 Android `native_act`（消费 `wait_text`）；Desktop CDP 语义定位器生成随机标记 `ml_<10hex>` 打 `[data-mio-loc]` 属性，未命中时返回按分词打分的前 **5 个最相近可见候选**；`click` 发真实可信 `Input.dispatchMouseEvent`（可见窗带 4 步缓动虚拟光标）；`fill`/`clear` 走 React/Vue 安全原生原型链 `value` setter + `input`/`change` 事件 |
| **`browser_touch`** | `Write` · `120s` | `action*` (`tap`/`double_tap`/`long_press`/`swipe`), `x/y` 或 `from_x/from_y/to_x/to_y`（严格 `0..1000` 整数）, `duration_ms?` (`long_press` `200..5000` 默认 600；`swipe` `50..3000` 默认 260), `tab_id?` | 即使走 Android `native_touch`（真实 `MotionEvent`）也会先跑 `build_touch_js` 强检坐标；Desktop 映射到 `innerWidth/Height` 派发 `pointer*`/`mouse*`/`click`/`dblclick`/`contextmenu`，`swipe` 分 6 步插值并补 `window.scrollBy` |
| **`browser_eval`** | `Write` · `120s` | `expression*`（硬上限 **`16,000` 字符**）, `timeout_ms?` (`100..30000`, 默认 `15000`), `tab_id?` | Desktop 走 CDP `Runtime.evaluate(returnByValue: true, awaitPromise: true)`（底层 RPC 读响应硬上限 20s）；Android 走 JNI `eval_js`（默认 15s） |
| **`browser_cookies`** | **`Write`** · `120s` | `action*` (`list`/`clear_domain`), `domain?`, `tab_id?` | **连 `list` 也受 `Write` 门控且绝不回传 Cookie value**（仅输出 `domain: name [HttpOnly]`）；`clear_domain` 按域名后缀逐条调用 `Network.deleteCookies` |

---

## 三、21 件 `device_*` 工具逐件逻辑

### A. 屏幕、控件树与前台窗口（4 件，均为 `Read`）

| 工具名 | 注册条件 | 参数 | 内部执行逻辑与三端实现 |
|---|---|---|---|
| **`device_screenshot`** | `supports_screenshot` | `{}` | 输出原屏分辨率、图片分辨率、`file_uri` 与坐标换算公式，并置入 **`model_images`**。**Windows**：Per-Monitor DPI V2 GDI `BitBlt`（长边 ≤1280, JPEG q=82, 保留 16 张），锁屏失败回退 `PrintWindow`。**Android**：`VirtualDisplay` → 特权 Root/Shizuku `screencap -p` → `MediaProjection`（长边 ≤1568, q=85, 保留 20 张） |
| **`device_dump_ui`** | `supports_ui_tree` | `full?=false`, `via_adb?=false` *(仅 Android)* | **Windows**：专用常驻 STA COM 线程 `mio-win-uia-sta`（5s 超时）走 `ControlViewWalker`（深 ≤8、遍历 ≤1500、输出 `full ? 260 : 140` 节点）。**Android**：`via_adb` 或无障碍未连走 `uiautomator dump`（≤30k 字），否则遍历无障碍树输出精简 XML |
| **`device_find_element`** | `supports_ui_tree` | `text?` / `id?` / `desc?`（至少其一）, `exact?=false`, `limit?=5` (`1..20`) | 命中返回坐标框与中心点 `(cx,cy)` 及能力标记；未命中时按 `text_overlap_score` 给相近候选并引导 `device_dump_ui` |
| **`device_get_current_app`** | `!headless` | `{}` | 返回 `app` / `activity` / `title?`。Windows 用 `GetForegroundWindow` + `QueryFullProcessImageNameW`；Android 用无障碍或特权 Shell 回退 |

### B. 坐标、手势与系统按键（4 件，均为 `Write`）

| 工具名 | 参数 | 内部执行逻辑与三端实现 |
|---|---|---|
| **`device_tap`** | `x*`, `y*`（物理像素）, `button?` (`left`/`right`/`middle`), `double_click?=false` *(后两项仅 Windows)* | **Windows**：检多屏虚拟桌面边界 → `SetCursorPos` → `SendInput`（失败提示 UAC 高权窗口）。**Android**：`VirtualDisplay` → 无障碍手势 → 特权 Shell `input tap` |
| **`device_long_press`** | `x*`, `y*`, `duration_ms?=800` (`200..3000`) | **Windows**：`MOUSEEVENTF_LEFTDOWN` + `sleep` + `LEFTUP`。**Android**：`VirtualDisplay` → 无障碍长按 → 特权 Shell `input swipe x y x+1 y dur` |
| **`device_swipe`** | `direction*` (`up`/`down`/`left`/`right`), `distance?=0.5` (`0.1..1.0`) | **Windows**：映射为滚轮事件（`ticks = round(distance*6).clamp(1,12)`，`up` 发负滚轮露下页与手机上滑方向语义一致）。**Android**：`VirtualDisplay` → 无障碍滑动 → 特权 Shell `input swipe` |
| **`device_system_action`** | `action?` (`back`/`home`/`recents`/`notifications`), `hotkey?` *(仅 Windows，优先于 `action`)* | **Windows**：`home→win+d`、`recents→win+tab`、`back→alt+left`、`notifications→win+n`，解析 VK 码顺按后**保证逆序全释放防修饰键卡死**。**Android**：`VirtualDisplay` → 无障碍全局动作 → 特权 Shell `input keyevent` |

### C. 语义控件、输入、滚动与等待（4 件）

| 工具名 | Access | 参数 | 内部执行逻辑与平台差异 |
|---|---|---|---|
| **`device_click_element`** | `Write` *(需 `supports_ui_tree`)* | `text?`/`id?`/`desc?`（至少其一）, `exact?=false` | **Windows 非抢占优先**：UIA STA 依次试 `InvokePattern` → `TogglePattern` → `SelectionItemPattern`（不挪鼠标不抢焦点），都不支持才回退坐标 `tap`。**Android**：向上寻可点击祖先 `ACTION_CLICK` |
| **`device_input_text`** | `Write` | `text*`, `target_text?`/`target_id?`/`target_desc?` | **Windows 三级写入**：① 目标 UIA `ValuePattern::SetValue` 直写 → ② 当前焦点 `ValuePattern` → ③ **无损剪贴板兜底**（备份原剪贴板 → 写字 → Ctrl+V → 恢复/清空原剪贴板）。**Android**：点击聚焦 300ms 后走无障碍 `ACTION_SET_TEXT` |
| **`device_scroll_to_element`** | `Write` *(需 `supports_ui_tree`)* | `text*`, `id?`, `desc?`, `direction?="up"`, `max_swipes?=6` (`1..15`) | 循环查当前屏，未中则 `swipe` 并等待（Windows 250ms / Android 450ms）直至命中或耗尽 |
| **`device_wait_for`** | `Read` · **`Exclusive`** | `element?`, `package?`, `duration_ms?` (`100..30000`), `timeout_ms?=10000` (`500..60000`) | **跨平台细微差异**：Windows 仅当 `element` 与 `package` 均空才走 `duration_ms`，否则 250ms 轮询（超时返 `Err`）；Android 若传 `duration_ms` 优先直接延时，否则监听窗口/控件变化（超时返含当前包名的 `Ok`） |

### D. 应用、链接、剪贴板、通知与 ADB Shell（9 件）

| 工具名 | Access / 条件 | 参数 | 内部执行逻辑与安全防线 |
|---|---|---|---|
| **`device_launch_app`** | `Write` | `package*` | **Windows 硬核白名单**：`validate_launch_app_target` 拒 Shell 元字符/UNC/23 种脚本扩展名/ADS/`..` → 先激活可见窗口 → 按 `App Paths` / `PATH` / 开始菜单 `.lnk` 解析并 `canonicalize_local_exe` 复核后以 **`CreateProcessW`** 直启（永不走 `cmd`/`ShellExecute`）。**Android**：优先 `VirtualDisplay` 启动，否则 `PackageManager` |
| **`device_list_apps`** | `Read` | `filter?`, `limit?=50` (`1..200`) | Windows `EnumWindows` 枚举可见标题窗口；Android 枚举有启动 Intent 的已装应用 |
| **`device_get_app_info`** | `Read` | `package*` | Windows 返回进程名/PID/标题/路径/响应状态 (`IsHungAppWindow`)；Android 返回包信息与版本 |
| **`device_open_url`** | `Write` | `url*` (`#[serde(deny_unknown_fields)]`) | **纵深防线**：入口 `validate_http_url` 仅放行 `http/https`；Windows 后端复检后 `ShellExecuteW`；Android 经 Rust JNI 桥 → `AndroidRustHostBridge` → `AndroidDeviceBackend.openValidatedUrl` **三重校验**后再发 `ACTION_VIEW` |
| **`device_clipboard_get`** | `Read` | `{}` | Windows `OpenClipboard`（6×15ms 重试 + RAII 关闭）读 `CF_UNICODETEXT`，**硬限 4M UTF-16 units (8 MiB) 防 OOM**；Android 读 `ClipboardManager` |
| **`device_clipboard_set`** | `Write` | `text*` | Windows `EmptyClipboard` + `GlobalAlloc` + `SetClipboardData`（成功后所有权移交 OS）；Android 写 `ClipboardManager` |
| **`device_read_notifications`** | `Read` *(仅 Android)* | `limit?=10` (`1..20`) | 读无障碍进程内通知 + Toast 缓冲，按 UTC `[HH:MM:SS]` 格式化 |
| **`device_read_toast`** | `Read` *(仅 Android)* | `limit?=5` (`1..20`) | 仅过滤 Toast 记录 |
| **`device_adb_shell`** | **`Shell`** *(仅 Android)* | `command*`, `timeout_ms?=15000` (`1000..60000`) | 走 Shizuku ADB 或 Root 特权通道，输出经 `capBridgeOutput` 截断；未实现 `remember_pattern`，`GUARDED` 下逐次审批 |
