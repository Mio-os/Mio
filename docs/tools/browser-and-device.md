> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：12 件 `browser_*` 与 21 件 `device_*` 工具的条件注册、动态 Schema 注入、参数契约与各平台后端实现

# 浏览器自动化与设备操控工具（33 件）

本文档说明 `browser`（12 件）与 `device`（21 件）两组宿主机交互工具的注册条件、参数定义及在 Desktop（CDP / Win32 UIA）与 Android（WebView / 无障碍 / Shizuku / Root / 虚拟屏）上的执行逻辑。

相关源码：[descriptors.rs](../../core-rs/crates/mio-tools/src/descriptors.rs) · [browser_tools.rs](../../core-rs/crates/mio-tools/src/browser_tools.rs) · [browser_action_tools.rs](../../core-rs/crates/mio-tools/src/browser_action_tools.rs) · [browser_locator.rs](../../core-rs/crates/mio-tools/src/browser_locator.rs) · [device_tools.rs](../../core-rs/crates/mio-tools/src/device_tools.rs) · [device_extra_tools.rs](../../core-rs/crates/mio-tools/src/device_extra_tools.rs) · [platform.rs](../../core-rs/crates/mio-tools/src/platform.rs)

---

## 一、条件注册、调度属性与动态 Schema

### 1.1 按宿主机能力条件注册

- **`browser_*`（12 件，整组注册或整组跳过）**：仅当 `platform.browser.is_some() && browser.is_available()` 时注册（Desktop 探测到 Chrome/Edge/Chromium 或配置了外部 CDP URL；Android 通过 JNI `browser/available` 探测），注册后节点在 `nodeCapabilities` 中声明 `"browser"`。
- **`device_*`（21 件，按子能力裁剪）**：仅当 `platform.device.is_some() && !caps.headless` 时注册（macOS、Linux 与无头节点当前不挂载设备后端，注册数量为 `0`）：
  - **基础集（13 件）**：`get_current_app`、`tap`、`long_press`、`swipe`、`system_action`、`input_text`、`launch_app`、`wait_for`、`list_apps`、`get_app_info`、`open_url`、`clipboard_get`、`clipboard_set`。
  - **`supports_ui_tree`（+4 件）**：`dump_ui`、`find_element`、`click_element`、`scroll_to_element`。
  - **`supports_screenshot`（+1 件）**：`screenshot`。
  - **`supports_notifications`（+2 件，仅 Android）**：`read_notifications`、`read_toast`。
  - **`supports_adb_shell`（+1 件，仅 Android）**：`adb_shell`。
  - 各平台实际挂载数量：Windows 为 `18` 件，Android 为 `21` 件，无头节点为 `0` 件。

### 1.2 调度与参数校验共性

- **暴露与占用**：33 件工具均为 `Tier = Deferred`、`Occupancy = ForegroundExclusive`、`mutates_workspace = false`、`invalidate_scopes = []`。
- **互斥资源槽**：`browser_*` 归属 `ToolResourceLock::Browser`，`device_*` 归属 `ToolResourceLock::Device`。在当前批调度器中，非 `None` 资源槽均按全局串行屏障执行，不会并发运行。
- **超时档位**：`browser_wait` 为 `LongWait`（`330s`），其余 32 件均为 `Default`（`120s`）。
- **参数校验**：33 件全部经过外层 `validate_known_args` 校验；其中 `browser_session`、`browser_tabs`、`browser_open`、`browser_wait`、`device_open_url` 同时带有 `#[serde(deny_unknown_fields)]`。

### 1.3 `DeviceCapabilities` 动态 Schema 注入

部分 `device_*` 工具在构建 JSON Schema 时按宿主机能力增删字段，未注入的字段在其他平台传入会被 `validate_known_args` 直接拒绝：

1. `device_dump_ui`：仅在 `supports_adb_shell == true`（Android）时注入 `via_adb`。
2. `device_tap`：仅在 `supports_right_click == true`（Windows）时注入 `button` 与 `double_click`。
3. `device_system_action`：仅在 `supports_hotkeys == true`（Windows）时注入 `hotkey`。
4. `device_screenshot` / `device_dump_ui`：工具描述文本动态拼入当前 `platform_name`。

---

## 二、12 件 `browser_*` 工具详解

### 2.1 会话生命周期与标签页（4 件，`Write`）

- **`browser_session`**
  - **参数**：`action*`（`start` / `status` / `close`），`url?`（非空时校验 `validate_http_url`），`desktop?`，`reveal? = false`。
  - **行为**：`status` 不触发浏览器冷启动，返回 `{status,running,visible,desktopMode,backend,available,tabs}`；Desktop 在无头模式切换为可见窗口（`start` + `reveal=true`）时，先关闭当前无头实例再复用同一 `browser_profile` 拉起可见窗口以保留 Cookie；`close` 在托管模式下先发送 CDP `Browser.close`（等待 1.2s 刷盘）再清理进程树，在外部 CDP 模式下仅关闭标签页而不终止外部浏览器。
- **`browser_tabs`**
  - **参数**：`action*`（`list` / `new` / `switch` / `close`），`tab_id?`，`url?`，`desktop?`。
  - **行为**：`list` 不触发冷启动；Desktop 下 `new` 受 `MAX_OPEN_TABS = 12` 限制，先创建 `about:blank` 再执行 `Page.navigate`；`switch` 先通过 `validate_cdp_tab_id`（`[A-Za-z0-9_-]`，长度 `<= 128` 字节）校验再请求 `/json/activate/{id}`；`close` 支持 `tab_id="all"` 清空全部标签，关闭单标签时同步清理缓存的 WebSocket 连接。
- **`browser_open`**
  - **参数**：`url*`（经 `validate_http_url` 校验），`new_tab? = false`，`desktop?`，`tab_id?`。
  - **行为**：`new_tab=false` 且未传 `tab_id` 时，若当前无可用标签会自动回退为新建标签；`desktop=false` 时先打开 `about:blank` 设置 `390×844` 移动视口与 `MOBILE_UA`，再发起导航以确保首包携带移动 UA；Desktop 导航后执行 `wait_page_settled`（最多等待 4s，每 100ms 轮询 `readyState !== 'loading'`）并返回最终标题与 URL。
- **`browser_handoff`**
  - **参数**：`reason*`，`kind?`（`login` / `captcha` / `payment` / `permission` / `other`）。
  - **行为**：将页面移交用户人工操作（如登录、验证码或支付）。Desktop 若当前处于无头态会复用原 `browser_profile` 重启可见窗口；Android 通过 JNI 弹出可见 WebView 面板并开启 `manual_control` 人工接管锁，接管期间拒绝自动 `touch` 操作。

### 2.2 页面观察、读取与截屏（3 件，`Read`）

- **`browser_observe`**
  - **参数**：`query?`，`kind?`（8 类交互角色过滤），`region?`，`scope?`（`loaded` / `viewport`），`offset? = 0`，`text_offset? = 0`，`tab_id?`。
  - **行为**：Android 优先调用 `native_observe`（在隔离世界中生成 `documentId:id` 控件引用）；Desktop 执行 `build_observe_js` 扫描 13 类可见交互元素，单页最多返回 `60` 个控件（附归一化 `0..1000` 中心坐标 `[cx,cy]`）、最多 `5` 张表（每表 `8 行 × 8 列`）及每页 `1,200` 字正文摘要；`query` 无命中时返回换词提示。
- **`browser_read`**
  - **参数**：`format?`（`markdown` / `html` / `text`），`selector?`，`slice?`，`script?`，`max_chars? = 24000`（`500..80000`），`tab_id?`。
  - **行为**：Android 调用 `native_read`（`selector` 未命中时回退整页并标记 `selector_fallback: true`）；Desktop 读取 `selector`（未命中直接报错）或整页 `outerHTML`（失败时回退 16k 纯文本快照），转换为 Markdown（剥离脚本与导航栏，屏蔽 `javascript:`、`vbscript:`、`data:` 链接），再依次应用 `slice`（`N` 或 `start-end`）、`script`（`line:a-b` 或正则 `<= 512B` / `256 KiB` DFA 限制）与 `max_chars` 截断。
- **`browser_screenshot`**（显式 `Exclusive`）
  - **参数**：`grid? = false`，`numbers? = false`，`quality?`（`10..100`），`save_path?`，`tab_id?`。
  - **行为**：`save_path` 仅允许 `workspace_root` 内的相对安全路径（不走特权文件通道，也不生成 `deliverables`）。Android 使用原生视图叠层；Desktop 先创建 `ScreenshotOverlayGuard`（Drop 时在 2s 超时内异步移除 `#__mio_shot_overlay__`），按需注入 `0..1000` 坐标网格与最多 `80` 个交互编号徽章，截图结束或取消时自动清理叠层。未指定 `save_path` 时写入临时目录（最多保留 20 张），并将路径填入 `model_images` 回传给多模态模型。

### 2.3 等待、交互、触控、脚本与 Cookie（5 件）

- **`browser_wait`**（`Read` · `Exclusive` · 超时 `330s`）
  - **参数**：`condition*`（`text_appear` / `text_disappear` / `selector_appear` / `selector_disappear` / `url_contains` / `ms`），`value?`（非 `ms` 必填），`timeout_ms?`（`50..15000`，`ms` 默认 `1000`，其余默认 `5000`），`tab_id?`。
  - **行为**：全程响应 `ctx.cancel`；Android 调用 `native_wait`，Desktop 对非 `ms` 条件每 `250ms` 轮询一次 `eval_js` 直至返回 `"true"` 或超时报错。
- **`browser_act`**（`Write` · `120s`）
  - **参数**：`action*`（`click` / `fill` / `select` / `clear` / `hover` / `press_key` / `scroll` / `scroll_to` / `back` / `forward` / `reload` 共 11 种），`locator?`（`by`: `role`/`text`/`label`/`placeholder`/`css`，以及 `value`、`role`、`exact`、`index`、`within`），`target?`，`value?`，`direction?`，`wait_text?`，`tab_id?`。
  - **行为**：Android 优先走 `native_act`（支持 `wait_text`）；Desktop CDP 语义定位器为目标打上随机属性 `[data-mio-loc="ml_<10hex>"]`，未命中时按分词匹配度返回前 `5` 个可见候选元素。`click` 发送 `Input.dispatchMouseEvent`（可见窗口附带 4 步缓动虚拟光标）；`fill` 与 `clear` 调用原生原型链 `value` setter 并派发 `input`/`change` 事件以兼容 React/Vue 受控组件。
- **`browser_touch`**（`Write` · `120s`）
  - **参数**：`action*`（`tap` / `double_tap` / `long_press` / `swipe`），`x`/`y` 或 `from_x`/`from_y`/`to_x`/`to_y`（`0..1000` 归一化整数），`duration_ms?`（`long_press` 为 `200..5000` 默认 `600`；`swipe` 为 `50..3000` 默认 `260`），`tab_id?`。
  - **行为**：两端均先通过 `build_touch_js` 校验坐标范围；Android 随后派发原生 `MotionEvent`，Desktop 则换算为视口 `innerWidth/Height` 坐标，依次派发 `pointer*`、`mouse*`、`click` / `dblclick` / `contextmenu` 事件（`swipe` 分 6 步插值并补充 `window.scrollBy`）。
- **`browser_eval`**（`Write` · `120s`）
  - **参数**：`expression*`（上限 `16,000` 字符），`timeout_ms?`（`100..30000`，默认 `15000`），`tab_id?`。
  - **行为**：Desktop 调用 CDP `Runtime.evaluate(returnByValue: true, awaitPromise: true)`（底层 RPC 响应超时上限 20s）；Android 调用 JNI `eval_js`（默认 15s）。
- **`browser_cookies`**（`Write` · `120s`）
  - **参数**：`action*`（`list` / `clear_domain`），`domain?`，`tab_id?`。
  - **行为**：`list` 同样需要 `Write` 权限，且仅返回 `domain: name [HttpOnly]`，不回传任何 Cookie 值；`clear_domain` 按域名后缀匹配逐条调用 `Network.deleteCookies`。

---

## 三、21 件 `device_*` 工具详解

### 3.1 屏幕捕获、控件树与前台应用（4 件，`Read`）

| 工具名 | 注册条件 | 参数 | Windows 与 Android 实现逻辑 |
|---|---|---|---|
| `device_screenshot` | `supports_screenshot` | `{}` | 返回原屏分辨率、缩放后图片尺寸、`file_uri` 与坐标换算比例，并写入 `model_images`。<br>• Windows：Per-Monitor DPI V2 GDI `BitBlt`（长边 `<= 1280`，JPEG `q=82`，保留 16 张），锁屏失败时回退 `PrintWindow`。<br>• Android：按 `VirtualDisplay` → Root/Shizuku `screencap -p` → `MediaProjection` 顺序降级（长边 `<= 1568`，`q=85`，保留 20 张）。 |
| `device_dump_ui` | `supports_ui_tree` | `full? = false`, `via_adb? = false` *(Android)* | • Windows：在常驻 STA COM 线程 `mio-win-uia-sta`（5s 超时）中运行 `ControlViewWalker`（深度 `<= 8`、遍历 `<= 1500`、输出 `full ? 260 : 140` 个节点）。<br>• Android：传 `via_adb=true` 或无障碍未连接时调用 `uiautomator dump`（截断为 30k 字符），否则遍历无障碍节点树输出精简 XML。 |
| `device_find_element` | `supports_ui_tree` | `text?` / `id?` / `desc?`（至少传一）, `exact? = false`, `limit? = 5` (`1..20`) | 命中时返回元素矩形框、中心点 `(cx, cy)` 与交互属性；未命中时按 `text_overlap_score` 返回相近候选并提示使用 `device_dump_ui`。 |
| `device_get_current_app` | `!headless` | `{}` | 返回当前前台 `app`、`activity` 与 `title?`。Windows 调用 `GetForegroundWindow` + `QueryFullProcessImageNameW`；Android 通过无障碍窗口事件或特权 Shell 获取。 |

### 3.2 坐标点击、手势与系统按键（4 件，`Write`）

| 工具名 | 参数 | Windows 与 Android 实现逻辑 |
|---|---|---|
| `device_tap` | `x*`, `y*`（物理像素）, `button?` (`left`/`right`/`middle`), `double_click? = false` *(后两项仅 Windows)* | • Windows：校验多显示器虚拟桌面坐标范围后执行 `SetCursorPos` + `SendInput`（失败时提示可能命中 UAC 高权限窗口）。<br>• Android：按 `VirtualDisplay` → 无障碍手势 → 特权 Shell `input tap` 降级执行。 |
| `device_long_press` | `x*`, `y*`, `duration_ms? = 800` (`200..3000`) | • Windows：`MOUSEEVENTF_LEFTDOWN` 后等待指定时长再发送 `LEFTUP`。<br>• Android：按 `VirtualDisplay` → 无障碍长按手势 → 特权 Shell `input swipe x y x+1 y dur` 执行。 |
| `device_swipe` | `direction*` (`up`/`down`/`left`/`right`), `distance? = 0.5` (`0.1..1.0`) | • Windows：映射为鼠标滚轮事件（`ticks = round(distance * 6).clamp(1, 12)`，`up` 发送负向滚轮向下翻页，与触屏上滑方向一致）。<br>• Android：按 `VirtualDisplay` → 无障碍滑动 → 特权 Shell `input swipe` 执行。 |
| `device_system_action` | `action?` (`back`/`home`/`recents`/`notifications`), `hotkey?` *(仅 Windows，优先于 `action`)* | • Windows：预设映射 `home -> win+d`、`recents -> win+tab`、`back -> alt+left`、`notifications -> win+n`；解析虚拟键码顺序按下后，按逆序逐一释放避免修饰键残留。<br>• Android：按 `VirtualDisplay` → 无障碍全局动作 → 特权 Shell `input keyevent` 执行。 |

### 3.3 语义控件操作、文本输入与等待（4 件）

- **`device_click_element`**（`Write`，需 `supports_ui_tree`）
  - **参数**：`text?` / `id?` / `desc?`（至少传一），`exact? = false`。
  - **行为**：Windows 优先通过 UIA STA 线程依次尝试 `InvokePattern`、`TogglePattern`、`SelectionItemPattern`（不移动鼠标指针、不抢占前台焦点），均不支持时才回退坐标 `tap`；Android 沿节点向上查找可点击父节点执行 `ACTION_CLICK`。
- **`device_input_text`**（`Write`）
  - **参数**：`text*`，`target_text?` / `target_id?` / `target_desc?`。
  - **行为**：Windows 按三级降级输入：① 目标控件 UIA `ValuePattern::SetValue` 直接赋值 → ② 当前焦点控件 `ValuePattern` → ③ 剪贴板粘贴兜底（先备份原剪贴板内容，写入目标文本并发送 `Ctrl+V`，完成后恢复或清空原剪贴板）；Android 点击目标聚焦 300ms 后调用无障碍 `ACTION_SET_TEXT`。
- **`device_scroll_to_element`**（`Write`，需 `supports_ui_tree`）
  - **参数**：`text*`，`id?`，`desc?`，`direction? = "up"`，`max_swipes? = 6`（`1..15`）。
  - **行为**：循环检查当前屏幕控件树，未命中则执行一次 `swipe` 并等待界面稳定（Windows 等待 `250ms`，Android 等待 `450ms`），直至找到目标或达到 `max_swipes`。
- **`device_wait_for`**（`Read` · 显式 `Exclusive`）
  - **参数**：`element?`，`package?`，`duration_ms?`（`100..30000`），`timeout_ms? = 10000`（`500..60000`）。
  - **跨平台差异**：Windows 仅在 `element` 与 `package` 均未传时执行纯延时 `duration_ms`，否则按 `250ms` 轮询条件且超时返回错误（`is_error = true`）；Android 若传入了 `duration_ms` 则优先直接休眠，未传时才监听窗口或控件变化，且等待超时后返回包含当前包名的普通文本（`is_error = false`）。

### 3.4 应用管理、URL 打开、剪贴板、通知与 ADB Shell（9 件）

| 工具名 | Access / 条件 | 参数 | 执行逻辑与安全校验 |
|---|---|---|---|
| `device_launch_app` | `Write` | `package*` | • Windows：`validate_launch_app_target` 拦截 Shell 元字符、UNC 路径、23 类脚本扩展名、NTFS ADS 与 `..`；若已有同名可见窗口则直接激活，否则按 `App Paths`、`PATH`、开始菜单 `.lnk` 查找可执行文件，经 `canonicalize_local_exe` 复核后通过 `CreateProcessW` 直接启动（不经 `cmd` 或 `ShellExecute`）。<br>• Android：优先在 `VirtualDisplay` 内启动，否则通过 `PackageManager` 启动。 |
| `device_list_apps` | `Read` | `filter?`, `limit? = 50` (`1..200`) | Windows 调用 `EnumWindows` 列出带标题的可见窗口；Android 列出带启动 Intent 的已安装应用。 |
| `device_get_app_info` | `Read` | `package*` | Windows 返回进程名、PID、窗口标题、可执行路径与响应状态（`IsHungAppWindow`）；Android 返回应用包名、版本号等信息。 |
| `device_open_url` | `Write` | `url*`（`#[serde(deny_unknown_fields)]`） | 工具入口先通过 `validate_http_url` 限制仅允许 `http` / `https`；Windows 后端复检后调用 `ShellExecuteW`；Android 在 Rust JNI 桥、`AndroidRustHostBridge` 与 `AndroidDeviceBackend.openValidatedUrl` 三处校验后发送 `ACTION_VIEW`。 |
| `device_clipboard_get` | `Read` | `{}` | Windows 调用 `OpenClipboard`（最多重试 `6 × 15ms`，RAII 自动关闭）读取 `CF_UNICODETEXT`，上限 `4M` UTF-16 单元（`8 MiB`）；Android 读取 `ClipboardManager`。 |
| `device_clipboard_set` | `Write` | `text*` | Windows 执行 `EmptyClipboard` + `GlobalAlloc` + `SetClipboardData`（成功后句柄所有权移交系统）；Android 写入 `ClipboardManager`。 |
| `device_read_notifications` | `Read` *(仅 Android)* | `limit? = 10` (`1..20`) | 读取无障碍服务进程内的通知与 Toast 环形缓冲，按 UTC `[HH:MM:SS]` 格式化输出。 |
| `device_read_toast` | `Read` *(仅 Android)* | `limit? = 5` (`1..20`) | 从上述缓冲中仅过滤返回 Toast 记录。 |
| `device_adb_shell` | `Shell` *(仅 Android)* | `command*`, `timeout_ms? = 15000` (`1000..60000`) | 通过 Shizuku ADB 或 Root 特权通道执行命令，输出经 `capBridgeOutput` 截断；未实现 `remember_pattern`，在 `GUARDED` 模式下每次调用均需审批。 |
