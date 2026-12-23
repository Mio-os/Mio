> **状态**：CANONICAL · **最后核对**：2026-12-23 · **覆盖范围**：Desktop/Web（Tauri 2 + React + TS）原生宿主 10 个 IPC 命令、窗口 ACL、Sidecar 生命周期与缺口、12 个 Zustand Store 隔离状态机与 Web 鉴权

# Desktop / Web 外壳、Tauri 宿主与 Store 状态机

源码规模：`desktop/src/`（`designsystem/` 含 `OptionRow`/`LoadableContent`/`ShimmerBox` 等统一语义原语，`shared/` 含唯一模型选择源 `ModelOptionList`/`ModelSelect`/`ModelCapsule`/`ThinkingLevelSelector`）+ `desktop/src-tauri/` **4 个 Rust 文件** + `desktop/scripts/check-gates.mjs` **23 项架构门禁** + `desktop/tests/` Vitest 回归套件（含真 Sidecar 契约互测）。

---

## 一、Tauri 2 原生宿主与安全架构（`desktop/src-tauri/`）

核心源码：[lib.rs](../../desktop/src-tauri/src/lib.rs) · [sidecar.rs](../../desktop/src-tauri/src/sidecar.rs) · [tauri.conf.json](../../desktop/src-tauri/tauri.conf.json) · [capabilities/default.json](../../desktop/src-tauri/capabilities/default.json) · [capabilities/pet-overlay.json](../../desktop/src-tauri/capabilities/pet-overlay.json)

### 1.1 全部 10 个 Tauri IPC 命令与窗口 ACL

| IPC 命令 | 允许窗口 | 功能说明 |
|---|---|---|
| `desktop_runtime_info` | `main` / `pet_overlay` | 返回 OS、便携模式状态与 `shellCapabilities` 元信息 |
| `window_toggle_maximize` | **仅 `main`** | 统一无边框主窗最大化/还原切换；最大化前锁定物理矩形，还原后显式回写物理坐标与尺寸（规避 Windows `decorations: false` 下 `unmaximize()` 丢失原尺寸） |
| `sidecar_start` | **仅 `main`** | 启动或复用本地 `mio-server-rs` Sidecar，返回 `baseUrl` / `token` / `nodeId` |
| `sidecar_stop` | **仅 `main`** | 优雅停止本地 Sidecar |
| `sidecar_status` | **仅 `main`** | 惰性 `try_wait()` 探活并返回运行状态与最近日志（最多 60 行） |
| `pet_open_overlay` | **仅 `main`** | 创建或唤醒透明置顶无任务栏 `pet_overlay` 窗（`?window=pet_overlay`） |
| `pet_hide_overlay` | **仅 `main`** | 隐藏桌宠浮窗 |
| `pet_close_overlay` | `main` / `pet_overlay` | 销毁桌宠浮窗 |
| `pet_focus_main` | `main` / `pet_overlay` | 聚焦主窗口并广播 `mio-pet-overlay-focus-chat` |
| `pet_sync_state` | **仅 `main`** | 向桌宠窗推送 `mio-pet-state` 状态（主题同步走跨窗 `storage` 事件） |

- **窗口隔离防令牌窃取**：`require_main_window_label()` 强制限制所有 `sidecar_*` 与写控命令仅能从 `"main"` 发起，防止桌宠浮窗越权读取 Sidecar Bearer Token；`pet-overlay.json` 仅授予极小化的位置/尺寸/拖拽/事件权限。
- **主窗无边框与便携模式**：主窗配置 `create: false, decorations: false`，在 `setup()` 中编程创建以绑定便携目录（检测 `portable.flag` 或同级 `data/` → 隔离数据到 `<exe_dir>/data/{mio-core,webview2}`）。前端 [useDesktopWindowChrome.ts](../../desktop/src/shell/useDesktopWindowChrome.ts) 用 `e.currentTarget.contains(target)` 防 React Portal 合成冒泡误触发窗口拖动/双击最大化；关闭主窗设 `AppExitFlag` 并联动关桌宠窗。

### 1.2 Sidecar 生命周期、安全握手与现存工程缺口

- **正常握手链路**：
  - 二进制查找优先级：`MIO_SERVER_RS_PATH` → 可执行文件同级 / `binaries/` → resource dir → `CARGO_TARGET_DIR` → `core-rs/target/{release,debug}`。
  - 启动参数：`mio-server-rs --host 127.0.0.1 --port 0 --data-dir <dir> --ready-json`，64-hex 随机令牌**仅通过 `MIO_SERVER_TOKEN` 环境变量传入**（Windows 加 `CREATE_NO_WINDOW`），15s 握手超时（150ms 取消切片），有界排空管道（单行 ≤ `64 KiB`、保留 ≤ `60` 行日志），`ChildKillGuard` RAII + `RunningSidecar::drop` + 固定锁序 `start_lock -> inner`。
- **现存 4 项工程缺口（如实记录，纠偏旧文档）**：
  1. **无系统托盘 / 无开机自启**：`Cargo.toml` 为 `tauri = { version = "2", features = [] }`，零托盘代码（旧文档误写 `lib.rs` 含系统托盘）。
  2. **无运行期崩溃自动拉起**：握手成功后没有后台协程等待 `child.wait()`；若 Sidecar 中途崩退，`HttpTransport.subscribeSse()` 会以 `500ms → 8000ms` 退避死循环重连已死端口并提示「事件流异常」，需用户在节点页手动重连。
  3. **Windows 强杀/Abort 孤儿风险**：`Cargo.toml` 设 `panic = "abort"` 且未将 `mio-server-rs.exe` 加入 Win32 Job Object（`JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE`），主进程被任务管理器强杀或 abort 时 `Drop` 不跑。
  4. **无系统外链打开器且 `csp: null`**：未引入 `tauri-plugin-opener` / `tauri-plugin-shell`，外链依赖 WebView2 原生 `target="_blank"`。

---

## 二、12 个 Zustand Store 与多节点隔离状态机

`desktop/src/store/`（36 文件）与 `desktop/src/features/creation/creationStore.ts` 共托管 **12 个 Zustand Store**：

| Store | 作用域 | 职责与内存边界 |
|---|---|---|
| `nodeStore` | 全局 | 节点列表、当前连接节点、Sidecar 启停、`ServerInfoResponse` (`nodeCapabilities`)、连接切换总控 |
| `webAuthStore` | 全局 | Web 独立版锁屏鉴权状态机（阻塞 `AppShell` 挂载直至 `authenticated` 或 `bypass`） |
| `preferencesStore` | 全局 + **节点云端背景切片** | 偏好与外观配置；托管节点云端双槽壁纸（`follow_node` / `local`、`landscape`/`portrait` 视口自动切换与跨槽回退），按 `(nodeId, slot, version)` 持久化 IndexedDB 缓存与轻量元数据实现首帧秒开，接入 `registerNodeScopeReset` 切节点释放 `ObjectURL` 并按 `nodeId` 隔离本地覆盖（[wallpaperStorage.ts](../../desktop/src/store/wallpaperStorage.ts)） |
| `themeStore` | 全局 | 主题预设、色板与跨窗 `storage` 同步 |
| `layoutStore` / `navStore` | 全局 | 窗口档位、侧栏与路由状态 |
| `chatStore` | **节点隔离** | 会话列表、当前时间线、5 域运行态快照（`chatStreamLifecycle.ts`：256 会话有界终态/错误表） |
| `pageCacheStore` | **节点隔离** | 页面数据缓存（硬上限 **16 会话**） |
| `observerStore` | **节点隔离** | 可观测追踪缓存（硬上限 **32 会话**） |
| `flowTapStore` | **节点隔离** | FlowHub 实时信号流（硬上限 **64 条流 / 2048 待消费信号**） |
| `petStore` | **节点隔离** | 桌宠绑定与状态同步 |
| `creationStore` *(位于 `features/creation/`)* | **节点隔离** | ComfyUI / 生图 / 视频创作任务状态 |

### 三重防串台与并发竞态防线
1. **`registerNodeScopeReset()`（[nodeScopeReset.ts](../../desktop/src/store/nodeScopeReset.ts)）**：全部 6 个节点域 Store 及 `savedScrollMap`（64 会话 LRU）统一注册，在连接/切换/断开/删除节点或触发 401 时**同步原子清零**；本地存储键（`lastWorkspaceId`、`user.profile`、`petBinding`、`swr.usage`）全部按 `nodeId` 前缀隔离并由门禁禁止裸 `localStorage`。
2. **`captureEpoch()`（[epochGuard.ts](../../desktop/src/store/epochGuard.ts)）+ `useClientScope()`（[useClientScope.ts](../../desktop/src/shared/hooks/useClientScope.ts)）**：任何异步请求发回前核对节点与会话代次，过期响应直接丢弃。
3. **5 域单调版本防旧覆盖**：`chatStreamLifecycle.ts` 为每会话维护 `interactions` / `pendingQueue` / `todos` / `permission` / `liveState` 5 个单调版本计数器，防止慢速 HTTP `/snapshot` 覆盖更新的 SSE 增量。

---

## 三、API 传输层、Web 锁屏与 23 项架构门禁

- **契约客户端与移动端适配**：[socketContract.ts](../../desktop/src/api/socketContract.ts) 定义 `MioBackendClient` **268 个接口方法**（含节点背景配置与横/竖双槽壁纸 5 个方法），由 `httpMioClient.ts` + `httpMioP1Ops.ts` + `httpMioMediaOps.ts` + `httpTransport.ts` 分拆实现；`src/api/generated/` 存放 `providerCatalog.generated.ts`（可经 `generate_provider_catalog.py` 生成）与 `mioModel.generated.ts`。移动端 Web 壳（`MobileShellFrame.tsx`）同步保留完整工作视图切换（`SessionViewPopover`）、仅文本输入控件聚焦时自动让位底栏、设置树抽屉展开不自关/记忆保持且随宽窗或切页自动卸载、`MasterDetailLayout` `drill`/`stack` 双模与 `.mio-hover-reveal` 触屏常显、全局 LIFO Escape 调度栈（`pushEscapeHandler`）防止弹窗/下拉/浮层串关与误停生成、悬浮桌宠触屏单指防多指冲突与底栏避让、HTTP 局域网 `copyTextToClipboard` 降级，以及未选模型回退 `AppIcons.Model`（对齐安卓 `ModelChipMenu` / `ModelCapsule`）。
- **Web 锁屏三态门禁、TOTP 二步验证、安全中心与锁屏壁纸（[webAuth.ts](../../desktop/src/api/webAuth.ts) + [AuthLockGate.tsx](../../desktop/src/shell/AuthLockGate.tsx) + [AuthLockPanels.tsx](../../desktop/src/shell/AuthLockPanels.tsx) + [SecuritySection.tsx](../../desktop/src/features/settings/SecuritySection.tsx) + [SecurityTotpCard.tsx](../../desktop/src/features/settings/SecurityTotpCard.tsx)）**：
  - `webAuthStore` 托管 `setup_required`（OOBE 管理员初始化 + 非回环引导码）→ `locked`（玻璃胶囊 → 用户名+密码弹窗，30 天记住选项 + 429 倒计时）→ `totp_required`（6 位动态码 / 恢复码第二步验证）→ `authenticated` / `bypass`，以及仅存内存且随 `registerNodeScopeReset` 清零的原生短命 `scopedAdminToken`；
  - 设置页「服务配置 → 安全中心」（`security`）仅在独立/远端节点或 Web 态动态注册显隐（本机 Sidecar/安卓本机受管内核不展示），提供 TOTP 离线 SVG 二维码绑定与 8 组应急恢复码下载/重置/停用、改密、多设备 PAT 令牌签发（一次性明文展示）/吊销、持久化网页会话查看与单台/全员踢下线；
  - 锁屏底图联动 `/api/v1/auth/status` 的 `lockWallpaper`，按屏幕横/竖方向直拉 `/api/v1/auth/lock-wallpaper/{slot}?v={ver}`（服务端命中版本返回 `private, max-age=31536000, immutable` 强缓存；启用 `--hide-lock-profile` 或关闭锁屏展示时立即清空缓存并退回主题背景）；登录进入工作区时 `syncNodeBackground` 与聊天水合并行启动，客户端头像与壁纸上传前经 `optimizeImageForUpload` 自动缩放转轻量 WebP，且 `web_static.rs` 对静态 JS/CSS/HTML/SVG 开启有界内存 Gzip 压缩；
  - 同源 401 监听原子断开并重置全部节点 Store；全设备登出统一发送 `POST /api/v1/auth/logout?all=true`。
- **23 项前端机械门禁（[check-gates.mjs](../../desktop/scripts/check-gates.mjs)）**：`over600`、`cssOver600`、`fetchLeaks`、`iconLeaks`、`hoverLeaks`、`surfaceLeaks`、`designsystemPurity`、`sharedPurity`、`crossFeatureLeaks`、`hardcodedColorLeaks`、`settingsTreeDepthLeaks`、`settingsModalLeaks`、`dsBarrelLeaks`、`sharedBarrelLeaks`、`legacyDispatchLeaks`、`wholeStoreLeaks`、`assetPathLeaks`、`silentCatchLeaks`、`scrollJankLeaks`、`rawStorageLeaks`、`numberSnapbackLeaks`、`selectionMenuLeaks`、`hardcodedSizeLeaks`（StyleKit G1~G7 全局槽位与 CSS 组件私有 `--_*` 边界，详见 [stylekit-dimension-slots.md](stylekit-dimension-slots.md)）。
