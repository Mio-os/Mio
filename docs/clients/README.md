> **状态**：CANONICAL · **最后核对**：2026-12-23 · **覆盖范围**：`docs/clients/` Android、Desktop（Tauri 2）与 Web 外壳客户端架构总览与目录导航

# 客户端模块总览（Android / Desktop / Web）

Mio 的全部前端外壳（Android Jetpack Compose、Windows/macOS/Linux Tauri 2 桌面端、以及独立浏览器 Web 外壳）严格遵循两大铁律（见 [ADR-0002](../adr/0002-union-ui-and-dual-capability-tables.md)）：

1. **三端 UI 全能力共集**：不在代码里按客户端自身设备写死阉割业务功能；只要所连节点 `/api/v1/info` 的 `nodeCapabilities` 宣告了某能力，任意端都应提供对应的配置与交互界面。
2. **能力双表严格分离**：远端/本机节点业务能力只看 `nodeCapabilities`（19 项）；窗口栏、透明桌宠悬浮窗、Android 16 流体云等本机外壳特性只看 `shellCapabilities`，绝不混用。

---

## 一、客户端模块文档目录

| 文档 | 覆盖范围 | 核心内容 |
|---|---|---|
| [parity-matrix.md](parity-matrix.md) | **Desktop ↔ Android 全功能与能力门控对齐矩阵** | 逐项列出已对齐功能、**刻意平台差异**（Muse 底抽屉 vs 内联折叠、Compose AST vs Streamdown）与**当前真实缺口**（Desktop 5 项未门控能力、系统托盘/外链打开器缺失等） |
| [chat-render-and-playout.md](chat-render-and-playout.md) | **对话渲染、平滑出字、AST 编译器与滚动锚定** | Android `AdaptiveDeltaDepot`（储煤仓）、`ChatPresentationPipeline`、`ChatDocumentCompiler` 4 路径 + `.mdpack` v5、`RichContentHost` + `client/websandbox`、Composer/Slash/History/BackgroundCenter；Desktop Streamdown + `mioSlimShikiPlugin` + `useTimelineScroll` |
| [android-host-and-jni.md](android-host-and-jni.md) | **Android 宿主生命周期、9 域 JNI 桥、远程客户层与流体云** | 53 Gradle 模块全景、冷启 600ms Splash / TTFD / BaselineProfile、`BackendRouter` `loopbackBootLatch`、**9 域 JNI 反向插头协议**、`ServerEventStream` 续传、`RemoteSessionHub` 5 域合并、Android 16 流体云 `app/notify`、以及 `core/*` 中活跃契约与待清理 JVM 死代码清单 |
| [android-appearance-and-platform.md](android-appearance-and-platform.md) | **Android 视觉玻璃管线、共享编辑器、浏览器/设备/桌宠** | `client/designsystem` 3 层正交主题与 **3 模玻璃 GPU 管线**（`PassthroughTint` / `PreBlurredImage` / `Dynamic`）+ `MotionPhotoReader`、`client/editor` 间隙缓冲、`client/comfyeditor` 节点画布、`BrowserBridge` 双世界、`VirtualDisplay` Root `app_process` IPC、`PetBehaviorEngine` 8 态与悬浮窗 |
| [desktop-shell-and-stores.md](desktop-shell-and-stores.md) | **Desktop / Web 壳、Tauri 原生宿主与 12 个 Zustand Store** | Tauri 10 个 IPC 命令与主窗/桌宠窗 ACL、便携模式、Sidecar 握手与当前崩溃/孤儿缺口、12 个 Store（含 `creationStore`）多节点隔离与 `epochGuard`/`useClientScope`、Web 锁屏鉴权与 `?all=1` 线协议 Bug |
| [stylekit-dimension-slots.md](stylekit-dimension-slots.md) | **双端 UI 风格尺寸槽位契约与四层归属标准** | 风格可替换几何槽位（G1~G7：`kits/<id>.css` + `@theme inline` / Android `LocalMioStyleKit` 五组 `@Immutable` 块）、系统硬底线护栏（44px 触控/安全区/弹层 `min()`）、组件私有 `--_xxx`/`private val` 与双端尺寸门禁 |
| [optical-surface-and-stylekits.md](optical-surface-and-stylekits.md) | **4 通道光学底座与多风格 StyleKit 接入示例指南** | 双端共用 4 通道光学流水线（外影 / 填充模糊 / 内影 / 方向微边）、纯新拟态（`mio_neumorphism`）与 iOS 液态玻璃（`mio_liquid_glass`）契约示例及分阶段落盘档案 |

> 工具卡片（10 态）、Diff、媒体卡、审批/钩子/追问弹窗、A2UI、MCP Apps 与 Plugin UI 沙盒的跨端契约集中在 [docs/tools/external-and-ui.md](../tools/external-and-ui.md)。
