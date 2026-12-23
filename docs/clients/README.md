> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：Android、Desktop（Tauri 2）与 Web 外壳客户端架构总览与目录索引

# 客户端模块总览（Android / Desktop / Web）

Mio 的三套前端外壳（Android Jetpack Compose、Windows/macOS/Linux Tauri 2 桌面端与独立浏览器 Web 端）共用同一套能力边界设计（见 [ADR-0002](../adr/0002-union-ui-and-dual-capability-tables.md)）：

1. **三端业务功能共集**：客户端不按本机操作系统硬编码隐藏业务功能；只要所连节点 `/api/v1/info` 的 `nodeCapabilities` 声明了某项能力，任意端均提供对应的配置与交互界面。
2. **能力双表分离**：节点业务能力由 `nodeCapabilities`（19 项）控制；自定义窗口栏、桌宠悬浮窗、Android 16 流体云等本机宿主特性由 `shellCapabilities` 控制，两张表独立判定。

---

## 客户端文档索引

| 文档 | 覆盖范围 | 主要内容 |
|---|---|---|
| [parity-matrix.md](parity-matrix.md) | Desktop ↔ Android 功能与能力门控矩阵 | 逐项列出 19 项 `nodeCapabilities` 门控、平台交互差异（移动端底抽屉 vs 桌面内联折叠、Compose AST vs Streamdown）及当前待补缺口（Desktop 4 项未门控能力、系统托盘与原生外链打开器缺失等） |
| [chat-render-and-playout.md](chat-render-and-playout.md) | 对话渲染、流式出字、AST 编译与滚动锚定 | Android `AdaptiveDeltaDepot` 流式平滑器、`ChatPresentationPipeline`、`ChatDocumentCompiler` 4 路径与 `.mdpack` v5、`RichContentHost` 与 `client/websandbox`、输入栏与后台中心；Desktop Streamdown、`mioSlimShikiPlugin` 与 `useTimelineScroll` |
| [android-host-and-jni.md](android-host-and-jni.md) | Android 宿主生命周期、9 域 JNI 桥与远程通信层 | 53 个 Gradle 模块分工、冷启动 600ms Splash 与 BaselineProfile、`BackendRouter` `loopbackBootLatch`、9 域 JNI 宿主桥接协议、`ServerEventStream` 续传、`RemoteSessionHub` 5 域合并、Android 16 流体云及 `core/*` 遗留 JVM 死代码清单 |
| [android-appearance-and-platform.md](android-appearance-and-platform.md) | Android 玻璃渲染管线、共享编辑器与宿主机能力 | `client/designsystem` 三层正交外观与 3 模玻璃 GPU 管线（`PassthroughTint` / `PreBlurredImage` / `Dynamic`）、`MotionPhotoReader`、`client/editor` 间隙缓冲、`client/comfyeditor` 节点画布、`BrowserBridge` 双世界、`VirtualDisplay` Root `app_process` IPC、`PetBehaviorEngine` 8 态引擎与悬浮窗 |
| [desktop-shell-and-stores.md](desktop-shell-and-stores.md) | Desktop / Web 外壳、Tauri 宿主与 12 个 Zustand Store | Tauri 10 个 IPC 命令与主窗/桌宠窗权限隔离、便携模式、Sidecar 握手与崩溃/孤儿进程缺口、12 个 Store（含 `creationStore`）多节点隔离与 `epochGuard`/`useClientScope`、Web 锁屏鉴权（TOTP、`?all=true` 全设备登出）及 23 项前端静态门禁 |
| [stylekit-dimension-slots.md](stylekit-dimension-slots.md) | 双端 UI 风格尺寸槽位契约与四层归属标准 | 可替换风格几何槽位（G1~G7：`kits/<id>.css` + `@theme inline` / Android `LocalMioStyleKit` 五组 `@Immutable` 块）、系统固定护栏（44px 触控热区、安全区、弹层 `min()`）、组件私有 `--_xxx`/`private val` 与双端尺寸门禁 |
| [optical-surface-and-stylekits.md](optical-surface-and-stylekits.md) | 4 通道光学底座与多风格 StyleKit 规范 | 双端共用的 4 通道光学流水线（外阴影 / 填充模糊 / 内阴影 / 方向微边）、新拟态（`mio_neumorphism`）与液态玻璃（`mio_liquid_glass`）实现细节、接入步骤及自动化验证索引 |

> 工具卡片（10 态）、Diff、媒体卡、审批/钩子/追问弹窗、A2UI、MCP Apps 与 Plugin UI 沙盒的跨端契约见 [docs/tools/external-and-ui.md](../tools/external-and-ui.md)。
