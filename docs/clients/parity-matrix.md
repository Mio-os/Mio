> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：Desktop/Web 与 Android 业务功能、19 项 `nodeCapabilities` 门控、渲染引擎与宿主能力的对齐状态与差异矩阵

# Desktop ↔ Android 功能与能力对齐矩阵

本文对照当前源码，逐项区分三端「已对齐能力」、「平台设计差异」与「待补工程缺口」。

---

## 一、19 项 `nodeCapabilities` 门控对齐表

| # | 能力键 (`nodeCapabilities`) | 分类 | Android UI 门控 | Desktop / Web UI 门控 | 状态判定 |
|---:|---|---|---|---|---|
| 1 | `core.chat` | 通用 | 常驻核心 | 常驻核心（未做显式隐藏） | 已对齐 |
| 2 | `workenv` | 通用 | 按能力显隐 | `hasNodeCapability("workenv")` | 已对齐 |
| 3 | `knowledge` | 通用 | 按能力显隐 | `hasNodeCapability("knowledge")` | 已对齐 |
| 4 | `memory` | 通用 | 按能力显隐 | `hasNodeCapability("memory")` | 已对齐 |
| 5 | `skills` | 通用 | 按能力显隐 | `hasNodeCapability("skills")` | 已对齐 |
| 6 | `plugins` | 通用 | 按能力显隐 | `hasNodeCapability("plugins")` | 已对齐 |
| 7 | `automation` | 通用 | 按能力显隐 | `hasNodeCapability("automation")` | 已对齐 |
| 8 | `media` | 通用 | 按能力显隐 | `hasNodeCapability("media")` | 已对齐 |
| 9 | `stats` | 通用 | 按能力显隐 | 未门控（`HomePage.tsx` 直接渲染统计，未检查 `stats`） | 缺口（Desktop 待补门控） |
| 10 | `web_search` | 通用 | 按能力显隐 | `hasNodeCapability("web_search")` | 已对齐 |
| 11 | `voice` | 通用 | 按能力显隐 | `hasNodeCapability("voice")` | 已对齐 |
| 12 | `creation` | 通用 | 按能力显隐 | `hasNodeCapability("creation")` | 已对齐 |
| 13 | `observability.flow` | 通用 | 按能力显隐 | `hasNodeCapability("observability.flow")` | 已对齐 |
| 14 | `browser` | 平台 | 按能力显隐 + `feature/browser` 浮窗 | `hasNodeCapability("browser")`（设置与工具配置页） | 已对齐（浮窗属 Android 宿主能力） |
| 15 | `mobile` | 平台 | `feature/tools` 移动设备、无障碍、Shizuku、Root、虚拟屏配置 | 未门控，无专属控制面板（仅在工具目录中列出） | 缺口（Desktop 远程连接 Android 节点时缺配置页） |
| 16 | `device` | 平台 | 设备操控工具配置与权限引导 | 未门控，无专属设备控制面板 | 缺口（Desktop 缺配置面板） |
| 17 | `workenv.proot` | 平台 | `feature/workenv` PRoot Linux 容器管理 | `hasNodeCapability("workenv.proot")` 跨节点远程管理 | 已对齐 |
| 18 | `local_audio` | 平台 | 本地录音、播放与语音输入控制 | 未门控（走浏览器 Web Audio 与服务端接口） | 缺口（未检查 `local_audio`） |
| 19 | `sandbox` | 平台 | 会话与工作环境沙箱模式选择 | `hasNodeCapability("sandbox")` | 已对齐 |

---

## 二、核心交互与渲染架构对齐表

| 能力域 | Android 实现 | Desktop / Web 实现 | 状态分类 |
|---|---|---|---|
| **主聊天列表方向与列表项契约** | 正向列表 + 极简拍平 TG 积木行（独立回合头、严格按过程块拆分的堆叠积木气泡、历史长文无缝 `openTop`/`openBottom` 切片、独立底栏）+ `TopStageAnchor` + 统一 `GlassSurface` | 同向正向列表（移植 Android `FollowState` 28px/12px 滞回 + `TopStageAnchor` + `use-stick-to-bottom` + `turnGrouping.ts` 历史前缀零重读） | 平台差异（移动端拍平切片 vs 桌面端整消息） |
| **思考/工具/钩子与多气泡回合呈现** | 回合顶栏右侧胶囊 `TurnProcessPill` + 两档底抽屉 `ProcessExecutionSheet`（50%→95%，折入 `GOAL`/`SAME_RUN` 回执）+ 同回合多段正文气泡 `CardGroup` 圆角融合 + 底部 `DeliverableBar` + `Summary` 免气泡壳 | 气泡内无框透明折叠时间线 `ProcessFoldRow.tsx` + 独立圆角 `MessageBubble.tsx` + `EventTriggerCard.tsx`（无底抽屉，无多气泡 `CardGroup` 融合） | 平台差异（大屏内联展开 vs 移动端省空间底抽屉） |
| **工具 10 态与流式入参** | 全部 10 态 + 实时字节计数 + 流中即展开 | 全部 10 态 + 实时字节计数 + 流中即展开 | 已对齐 |
| **Markdown / 代码 / 数学渲染** | `client/contentui` AST 4 路径编译器 + `.mdpack` v5 二进制缓存 + `SettledProse` 原生 `LazyColumn` 段级拍平 | `isPlainProseText` 快路径 + `streamdown ^2.8.2` + `mioSlimShikiPlugin`（48 语言 / 2 主题）+ KaTeX | 平台差异（原生 Compose vs Web DOM） |
| **流式出字平滑** | `AdaptiveDeltaDepot`（16ms/50ms EMA 速率追赶 + 滚动暂停无损缓冲） | React 批处理 + `PartPatch` 差量应用 | 平台差异 |
| **A2UI 交互卡片** | 原生 Jetpack `androidx.a2ui.compose` v0.9 + `A2uiCardHostRegistry(32)` + ordinal 身份 | `@a2ui/react` 同时支持 v0.9 与 v1.0 + 解析前限流（256 KiB / 深度 32 / 4096 节点） | 半对齐（Android 暂仅支持 v0.9） |
| **MCP Apps 沙盒** | `McpAppDialog` 双虚拟源隔离 WebView（`HOST_DOMAIN` + `GUEST_DOMAIN`） | `McpAppCard` `<iframe sandbox="allow-scripts" srcDoc>`（禁用 `allow-same-origin`） | 已对齐 |
| **HTML / Mermaid 全屏预览** | `RichContentHost` 单例共享 WebView + `client/websandbox` SSRF 拦截 + `vh` 400ms 校准 | 内联渲染，无独立全屏 `RichContentHost` 沙盒 | 平台差异 |
| **文件修改 Diff 卡片** | `ToolDiff` 支持 4 个 `workenv_*` 工具（缺 `workenv_apply_patch`） | 内联展示工具入参与结果（未实现专用并排 Diff 块） | 缺口 |
| **多节点状态隔离** | `BackendRouter` 代次切换 + `RemoteNodeSnapshotStore` 按 `nodeId` 隔离 + 5 域单调版本 | `registerNodeScopeReset` 6 个节点域 Store 同步清空 + `epochGuard` + `useClientScope` + 5 域单调版本 | 已对齐 |
| **三层认证、TOTP 与安全中心** | `NodeSecurityScreen` + `NodeSecurityTotpSection`（Compose `Canvas` 离线 QR）+ `RemoteNodeAuthRepository`（`X-Mio-Admin-Session` 15 分钟内存会话：OOBE、两步 TOTP 解锁、绑定/停用 2FA、8 组恢复码、改密、多设备 PAT、网页会话管理） | Web 走 `AuthLockGate`（OOBE、账号密码、TOTP 二步弹窗、持久化 Cookie、同源 CSRF）；安全中心 `SecuritySection` + `SecurityTotpCard`（内联 SVG 离线 QR + 8 组恢复码 `.txt` 下载，原生 Tauri 同步支持 `X-Mio-Admin-Session` 与两步 TOTP） | 已对齐 |
| **节点云端背景与双槽壁纸** | `NodeBackgroundSettingsCard` + `RemoteNodeBackgroundRepository`（跟随节点双槽横/竖回退 vs 本机覆盖保留实况照片；新拟态一体基底模式下非破坏性暂挂展示） | `NodeWallpaperSlots` + `PreferenceBackgroundCard`（Web 直读写节点壁纸；Desktop 跟随节点 vs 按 `nodeId` 隔离本地 IndexedDB 覆盖；新拟态一体基底模式下非破坏性暂挂展示） | 已对齐 |
| **4 通道光学底座与多风格 `StyleKit`** | 4 套内置风格骨架（`Classic` / `Floating` / `Neumorphism` / `LiquidGlass`）× 14 槽 × Compose `dropShadow`/`innerShadow` + `kyant.backdrop` 折射 | 3 套内置风格骨架（`mio_fluid` / `mio_neumorphism` / `mio_liquid_glass`）× 9 槽 × 3 套窗口外壳（`folder_frame` / `monolith_slab` / `floating_islands`） | 已对齐 |

---

## 三、本机外壳能力（`shellCapabilities`）对照表

| 宿主能力 | Android | Desktop (Tauri 2) | Web 独立版 |
|---|---|---|---|
| **嵌入式本地后端** | 主进程 JNI 直嵌 `libmio_ffi.so`（支持局域网热开关） | Tauri 托管 `mio-server-rs` Sidecar（`MIO_SERVER_TOKEN` 环境变量握手） | 不适用（直连托管前端的远端 `mio-server-rs`） |
| **后台进程守护 / 崩溃回收** | `MioDaemonService` 保活 + `loopbackBootLatch` | 缺口：无 Sidecar 崩溃监听自动拉起；Windows `panic="abort"` 下未绑定 Win32 Job Object 防孤儿进程 | 不适用 |
| **系统托盘 / 开机自启** | 不适用 | 未实现（`Cargo.toml` 未启用 `tray-icon`，无托盘代码） | 不适用 |
| **桌宠悬浮窗** | `feature/pets/overlay` `SYSTEM_ALERT_WINDOW` + IME 避让 + 8 态引擎 | `pet_overlay` 独立透明置顶 Tauri 窗口 + 跨窗事件同步 | 不支持 |
| **系统通知栏实时交互** | Android 16 流体云 `AgentLiveUpdateCoordinator`（通知内直接允许/拒绝/停止） | 未实现 | 不支持 |
| **外链打开与 CSP** | Chrome Custom Tabs / Intent + `validateHttpUrl` | 缺口：未接入 `tauri-plugin-opener`，`csp: null`，依赖 WebView2 默认 `target="_blank"` | 浏览器原生新标签页 |
