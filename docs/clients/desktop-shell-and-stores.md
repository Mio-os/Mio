> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：Desktop/Web（Tauri 2 + React + TypeScript）原生宿主 10 个 IPC 命令、窗口权限隔离、Sidecar 生命周期、12 个 Zustand Store 状态隔离与 Web 锁屏鉴权

# Desktop / Web 外壳、Tauri 宿主与 Store 状态机

Desktop 与 Web 前端共享 `desktop/src/` 代码库（`designsystem/` 提供 `OptionRow`、`LoadableContent`、`ShimmerBox` 等基础组件；`shared/` 提供统一模型选择组件 `ModelOptionList`、`ModelSelect`、`ModelCapsule`、`ThinkingLevelSelector`），桌面宿主由 `desktop/src-tauri/`（4 个 Rust 文件）承载，并配有 `desktop/scripts/check-gates.mjs`（23 项前端静态门禁）与 `desktop/tests/` Vitest 回归套件（含真实 Sidecar 契约互测）。

---

## 一、Tauri 2 原生宿主与窗口权限（`desktop/src-tauri/`）

相关源码：[lib.rs](../../desktop/src-tauri/src/lib.rs) · [sidecar.rs](../../desktop/src-tauri/src/sidecar.rs) · [tauri.conf.json](../../desktop/src-tauri/tauri.conf.json) · [capabilities/default.json](../../desktop/src-tauri/capabilities/default.json) · [capabilities/pet-overlay.json](../../desktop/src-tauri/capabilities/pet-overlay.json)

### 1.1 10 个 Tauri IPC 命令与窗口 ACL

| IPC 命令 | 允许调用窗口 | 功能说明 |
|---|---|---|
| `desktop_runtime_info` | `main` / `pet_overlay` | 返回当前操作系统、便携模式状态与 `shellCapabilities` 元信息 |
| `window_toggle_maximize` | 仅 `main` | 无边框主窗最大化/还原切换；最大化前缓存物理矩形，还原后显式回写物理坐标与尺寸，规避 Windows `decorations: false` 下 `unmaximize()` 丢失原窗口尺寸 |
| `sidecar_start` | 仅 `main` | 启动或复用本地 `mio-server-rs` Sidecar，返回 `baseUrl`、`token` 与 `nodeId` |
| `sidecar_stop` | 仅 `main` | 停止本地 Sidecar 进程 |
| `sidecar_status` | 仅 `main` | 惰性 `try_wait()` 探活，返回运行状态与最近日志（最多 60 行） |
| `pet_open_overlay` | 仅 `main` | 创建或唤醒透明置顶无任务栏 `pet_overlay` 窗口（`?window=pet_overlay`） |
| `pet_hide_overlay` | 仅 `main` | 隐藏桌宠悬浮窗 |
| `pet_close_overlay` | `main` / `pet_overlay` | 销毁桌宠悬浮窗 |
| `pet_focus_main` | `main` / `pet_overlay` | 聚焦主窗口并广播 `mio-pet-overlay-focus-chat` |
| `pet_sync_state` | 仅 `main` | 向桌宠窗推送 `mio-pet-state` 状态（主题同步走跨窗 `storage` 事件） |

- **窗口级令牌隔离**：`require_main_window_label()` 限制全部 `sidecar_*` 与写控命令仅能由 `"main"` 窗口发起，防止 `pet_overlay` 窗口读取 Sidecar Bearer Token；`pet-overlay.json` 仅授予最小化的窗口位置、尺寸、拖拽与事件权限。
- **无边框主窗与便携模式**：主窗配置 `create: false, decorations: false`，在 `setup()` 中动态创建以绑定便携数据目录（检测到 `portable.flag` 或同级 `data/` 目录时，将数据隔离至 `<exe_dir>/data/{mio-core,webview2}`）。前端 [useDesktopWindowChrome.ts](../../desktop/src/shell/useDesktopWindowChrome.ts) 使用 `e.currentTarget.contains(target)` 过滤 React Portal 合成事件冒泡，防止误触窗口拖拽或双击最大化；关闭主窗时置位 `AppExitFlag` 并联动销毁桌宠窗。

### 1.2 Sidecar 生命周期与当前工程缺口

- **启动与握手流程**：
  - 二进制查找顺序：`MIO_SERVER_RS_PATH` → 可执行文件同级目录 / `binaries/` → Tauri resource 目录 → `CARGO_TARGET_DIR` → `core-rs/target/{release,debug}`；
  - 启动参数：`mio-server-rs --host 127.0.0.1 --port 0 --data-dir <dir> --ready-json`，64 位十六进制随机令牌仅通过 `MIO_SERVER_TOKEN` 环境变量注入（Windows 附加 `CREATE_NO_WINDOW`）；
  - 生命周期防护：15s 握手超时（150ms 取消轮询切片）、有界标准流排空（单行上限 `64 KiB`，环形保留最近 `60` 行日志）、`ChildKillGuard` RAII + `RunningSidecar::drop` 回收，并固定锁顺序 `start_lock -> inner`。
- **现存 4 项工程缺口**：
  1. **无系统托盘与开机自启**：`Cargo.toml` 中 `tauri = { version = "2", features = [] }` 未开启托盘特性，无托盘逻辑。
  2. **无运行期崩溃自动拉起**：握手完成后无后台任务等待 `child.wait()`；若 Sidecar 运行期异常退出，`HttpTransport.subscribeSse()` 会按 `500ms → 8000ms` 退避重连原端口并提示「事件流异常」，需用户在节点页手动重连。
  3. **Windows 强杀或 Abort 孤儿进程风险**：`Cargo.toml` 配置了 `panic = "abort"`，且未将 `mio-server-rs.exe` 绑定至 Win32 Job Object（`JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE`），主进程被强制终止或 abort 时不会执行 `Drop`。
  4. **无原生外链打开器且 `csp: null`**：未接入 `tauri-plugin-opener` 或 `tauri-plugin-shell`，外链跳转依赖 WebView2 默认 `target="_blank"` 行为。

---

## 二、12 个 Zustand Store 与多节点状态隔离

`desktop/src/store/`（36 文件）与 `desktop/src/features/creation/creationStore.ts` 共管理 12 个 Zustand Store：

| Store | 作用域 | 职责与容量边界 |
|---|---|---|
| `nodeStore` | 全局 | 节点列表、当前活动节点、Sidecar 启停、`ServerInfoResponse`（`nodeCapabilities`）与连接切换调度 |
| `webAuthStore` | 全局 | Web 独立版锁屏鉴权状态机（未通过 `authenticated` 或 `bypass` 前阻止挂载 `AppShell`） |
| `preferencesStore` | 全局 + 节点背景切片 | 外观偏好与节点双槽壁纸（`follow_node` / `local`、`landscape`/`portrait` 视口自动切换与跨槽回退）；按 `(nodeId, slot, version)` 写入 IndexedDB 缓存保障首帧直出，切节点时释放 `ObjectURL` 并按 `nodeId` 隔离本地覆盖（[wallpaperStorage.ts](../../desktop/src/store/wallpaperStorage.ts)） |
| `themeStore` | 全局 | 主题预设、色板派生与跨窗口 `storage` 同步 |
| `layoutStore` / `navStore` | 全局 | 窗口断点档位、侧边栏折叠与路由状态 |
| `chatStore` | 节点隔离 | 会话列表、当前时间线与 5 域运行态快照（`chatStreamLifecycle.ts`：256 会话有界终态/错误表） |
| `pageCacheStore` | 节点隔离 | 页面 SWR 数据缓存（容量上限 16 个会话） |
| `observerStore` | 节点隔离 | 可观测性追踪缓存（容量上限 32 个会话） |
| `flowTapStore` | 节点隔离 | FlowHub 实时信号流（容量上限 64 条流 / 2048 条待消费信号） |
| `petStore` | 节点隔离 | 桌宠角色绑定与状态同步 |
| `creationStore`（`features/creation/`） | 节点隔离 | ComfyUI、图像与视频创作任务状态 |

### 2.1 多节点状态隔离与并发防护

1. **原子切换清零（`registerNodeScopeReset()`，[nodeScopeReset.ts](../../desktop/src/store/nodeScopeReset.ts)）**：全部 6 个节点隔离 Store 及 `savedScrollMap`（64 会话 LRU）统一注册复位回调，在连接、切换、断开、删除节点或收到同源 401 时同步原子清空；本地持久化键（`lastWorkspaceId`、`user.profile`、`petBinding`、`swr.usage`）均加 `nodeId` 前缀隔离，并由门禁禁止直接调用裸 `localStorage`。
2. **异步代次守卫（`captureEpoch()` [epochGuard.ts](../../desktop/src/store/epochGuard.ts) + `useClientScope()` [useClientScope.ts](../../desktop/src/shared/hooks/useClientScope.ts)）**：异步请求写回 Store 前校验发起时的节点与会话代次，跨代过期响应直接丢弃。
3. **5 域单调版本号**：`chatStreamLifecycle.ts` 为每个会话维护 `interactions`、`pendingQueue`、`todos`、`permission`、`liveState` 5 组单调递增版本计数器，防止延迟返回的 HTTP `/snapshot` 覆盖较新的 SSE 增量状态。

---

## 三、API 传输层、移动端适配、Web 锁屏与静态门禁

### 3.1 API 契约客户端与静态资源服务

- [socketContract.ts](../../desktop/src/api/socketContract.ts) 定义 `MioBackendClient` 共 268 个接口方法（含节点背景配置与横/竖双槽壁纸 5 个方法），按职责拆分在 `httpMioClient.ts`、`httpMioP1Ops.ts`、`httpMioMediaOps.ts` 与 `httpTransport.ts` 中实现。
- `src/api/generated/` 存放由契约脚本生成的 `providerCatalog.generated.ts`（`generate_provider_catalog.py`）与 `mioModel.generated.ts`。
- 服务端 `web_static.rs` 对前端静态产物（JS / CSS / HTML / SVG）启用有界内存 Gzip 压缩。

### 3.2 移动端浏览器外壳适配（`MobileShellFrame.tsx`）

在窄屏移动浏览器访问 Web 外壳时，保留完整功能并适配触屏交互：
- 保留完整工作视图切换（`SessionViewPopover`）与 `MasterDetailLayout` 的 `drill` / `stack` 双模式；
- 仅当文本输入控件聚焦时自动收起底部导航栏；悬浮桌宠支持单指拖拽防多指冲突及底栏高度避让；
- 设置树抽屉在点击条目后保持展开记忆，随窗口拉宽或路由离开自动卸载；
- `.mio-hover-reveal` 在触屏设备上常显；全局 LIFO Escape 调度栈（`pushEscapeHandler`）按栈顶顺序逐层关闭浮层/弹窗，避免误停流式生成；
- HTTP 局域网非安全上下文下 `copyTextToClipboard` 自动降级兼容；未选定模型时统一回退 `AppIcons.Model`（对齐 Android `ModelChipMenu` / `ModelCapsule`）。

### 3.3 Web 锁屏鉴权、TOTP 二步验证与安全中心

相关源码：[webAuth.ts](../../desktop/src/api/webAuth.ts) · [AuthLockGate.tsx](../../desktop/src/shell/AuthLockGate.tsx) · [AuthLockPanels.tsx](../../desktop/src/shell/AuthLockPanels.tsx) · [SecuritySection.tsx](../../desktop/src/features/settings/SecuritySection.tsx) · [SecurityTotpCard.tsx](../../desktop/src/features/settings/SecurityTotpCard.tsx)

- **锁屏状态流转**：`webAuthStore` 驱动 `setup_required`（OOBE 管理员初始化 + 非回环引导码校验）→ `locked`（锁屏胶囊 → 账号密码弹窗，支持 30 天记住登录与 429 冷却倒计时）→ `totp_required`（6 位动态码或应急恢复码二次验证）→ `authenticated` / `bypass`；原生桌面端短效管理会话令牌 `scopedAdminToken` 仅存内存，随 `registerNodeScopeReset` 清零。
- **安全中心（`security`）**：仅在连接独立/远端节点或处于 Web 模式时注册展示（本机 Sidecar 与 Android 内嵌服务不展示），提供 TOTP 离线内联 SVG 二维码绑定、8 组应急恢复码 `.txt` 下载/重置/停用、密码修改、多设备 PAT 签发（单次明文展示）与吊销、持久化网页会话列表及单台/全员下线（全设备登出调用 `POST /api/v1/auth/logout?all=true`）；同源 401 响应触发原子断连并重置全部节点域 Store。
- **锁屏与工作区壁纸加载**：锁屏底图读取 `/api/v1/auth/status` 的 `lockWallpaper` 元信息，按视口横/竖方向请求 `/api/v1/auth/lock-wallpaper/{slot}?v={ver}`（命中版本返回 `private, max-age=31536000, immutable` 强缓存；启用 `--hide-lock-profile` 或关闭锁屏展示时立即清空缓存并回退主题背景）。登录进入工作区时 `syncNodeBackground` 与聊天会话水合并行启动；客户端上传头像与壁纸前经 `optimizeImageForUpload` 自动缩放并编码为 WebP。

### 3.4 23 项前端静态门禁（[check-gates.mjs](../../desktop/scripts/check-gates.mjs)）

`pnpm check` 自动执行以下 23 项静态架构与代码卫生检查：

| 类别 | 门禁项 |
|---|---|
| **文件体积与分层边界** | `over600`、`cssOver600`、`designsystemPurity`、`sharedPurity`、`crossFeatureLeaks`、`dsBarrelLeaks`、`sharedBarrelLeaks` |
| **设计系统与尺寸槽位** | `iconLeaks`、`hoverLeaks`、`surfaceLeaks`、`hardcodedColorLeaks`、`hardcodedSizeLeaks`（校验 StyleKit G1~G7 槽位与 CSS `--_*` 私有变量边界，详见 [stylekit-dimension-slots.md](stylekit-dimension-slots.md)） |
| **设置树与交互规范** | `settingsTreeDepthLeaks`、`settingsModalLeaks`、`numberSnapbackLeaks`、`selectionMenuLeaks`、`scrollJankLeaks` |
| **状态、网络与错误处理** | `fetchLeaks`、`legacyDispatchLeaks`、`wholeStoreLeaks`、`assetPathLeaks`、`silentCatchLeaks`、`rawStorageLeaks` |
