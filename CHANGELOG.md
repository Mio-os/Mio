# Changelog

本文件按 [Keep a Changelog](https://keepachangelog.com/) 记录重要里程碑与架构变更（2026-12-15 之前历史文档与日志均完整保留于 Git 历史，随时可查）。

## [Unreleased]

### Added
- **Android 单进程默认主进程 Rust 与全量私有层收口**：
  - **单进程架构收口**：Android 默认切至主进程直嵌 Rust（`libmio_ffi.so`，16KB ELF 对齐），平时监听 `127.0.0.1:0`，开启「允许局域网连接」时同进程热切 `0.0.0.0:<port>` 并协同 `MioDaemonService` 前台保活；下线旧 `:mio_server` 独立进程（移除 `MioServerProcessService` / `AndroidServerNodeAssembly`），补齐 `MioApp.onTrimMemory` 缓存与空闲 WebView 回收及虚拟副屏重启防泄漏释放；
  - **DI 泄漏与后台守卫全收口**：全部 19 处 UI/导航 Koin 仓库直漏收口走 `MioApi`，守护后台广播接收器与 `JobService` 在 Rust 模式下严禁冷醒 JVM Room 争锁；
  - **浏览器桥与视觉回灌闭环**：修复 Android WebView 浏览器桥 6 处契约缺陷（`"ready"` 状态、`snapshot` 正文提取、真实 `tabId`、`handoff`、截图参数/扩展名、`cookies`），并打通 `ToolResult.model_images`（`device_screenshot` / `browser_screenshot` / MCP 图像）自动回灌模型上下文；
  - **备份与加密互通**：支持 Android 分离 `files/` + `databases/` 双向 ZIP v3 导入导出与并发快照无冲突，统一图像/视频配置走共享 Android Keystore `enc:v1:` 加密并水合 JVM `ComfyWorkflowStore`；
  - **全协议语音与手机端原生能力桥接**：Rust 完整实现 11 种 TTS 协议（含 MiMo/Gemini/OpenAI 真流式 PCM）与 6 种 ASR 协议、手机端 `device_read_notifications` / `device_read_toast` / `device_adb_shell` 与 `via_adb`，并经 JNI 桥接 `AndroidMediaCodec`（EXIF 纠偏/缩放/HEIC 转码与 MP4 探测）、`WebGrabEngine`、`GoogleLensUploader` 与 `AlarmManager` 穿透 Doze 唤醒；
  - **实时 `proot_ready`、特权文件桥、QuickJS Polyfill 与启动自维护**：容器装卸后 `/api/v1/info` 与 `sandboxReady` 实时刷新免重启；接通 Android 跨 UID 特权文件桥与默认执行轨（严格沙箱下 Fail-Closed 禁止绕过）；QuickJS 补齐 `atob`/`btoa`/`TextEncoder`/`TextDecoder`/`URL`/`URLSearchParams` 与 `mio.{backup,storage,debug,device}` / `mio.stats.storage` 系统桥；内核启动自动清扫孤儿上传附件并续跑未完成视频/ComfyUI 队列。

### Fixed
- **全仓四路深度审计缺陷清零（批次 A1 / A2 / B1 / B2 / B3+C）**：
  - **Rust 核心与安全加固（A1）**：修复 Android JNI `BridgeEnvelope` `JsonNull` 反序列化、`ProcessManager::attach_spawned` 竞态、技能路径穿越、特权文件桥防空字节/删根/超 2MB 防护、`code_exec` 会话白名单与 `ToolRevealRegistry` 围栏、纯聊天插件工具泄漏、插件子代理审批/沙箱绕过、密钥脱敏、Tier-3 `agent.hooks` 强拦截、`MediaStore` 路径归一化、`web_auth` 真实对端 IP 限流与 `logout?all=true` 鉴权、在线备份恢复原子落盘及 `mio-db` 主密钥落盘失败保护；
  - **Android 与桌面端 P0 崩溃清零（A2）**：清零残留 Koin 直漏（`RepositoryAndroidModule` / `AgentRuntimeModule` / `MioApp`）、修复 `stream-pcm` 偶字节对齐、`VideoTaskCard` 异步下载、`MobileBridge` 主线程剪贴板、远端节点防误重启、`202 VOICE_UNCONFIRMED` 双端显式提示与 SSE `seq` 归零、桌面 `BackgroundJobCard` React #31、Gemini TTS 载体类型、`PluginUiPanel` 资源内联与 `window.mioApp.invoke`、Tauri `sidecar_start` 互斥锁与 `Drop` 回收；
  - **官方插件与 Rust 核全量闭环（B1）**：新增 `plugin_host_domain.rs` 补齐 14 项 `mio.*` 领域桥，全面对齐 `qq_bot` / `telegram_bot` / `parallel_review` 契约，修复回合中 `steer` 切段去重、`DoomLoopTripped`、目标广播、自动压缩取消信号、`supports_image_input` 与多协议 LLM / 知识库 / 创作库 / 语音长尾缺陷；
  - **多平台沙箱、`mio-ffi` 与 Android 插头加固（B2）**：落地 Windows 按工作区独立 AppContainer SID 与严格 Job Object、Linux `bwrap` 缺目录跳过与 Landlock 断网 Fail-Closed、桌面 CDP `about:blank` + `Page.navigate` 与进程树回收、`mio-ffi` 4 线程/插件停机/`ConnectInfo`/`catch_unwind`、新增 `/api/v1/automations/tick` 供 Android Doze 唤醒即时触发、Android PRoot 断网空绑 `resolv.conf` 与 `RootfsDoctor` 校验、`BackendRouter` `/api/v1/info` 动态刷新、Android 14+ 截屏热缩放与特权冷启同步；
  - **桌面端交互闭环与长尾清理（B3+C）**：修复 `resetSessionConfig` 与记忆拒绝/冲突报错、Union UI `creation`/`voice` 能力门控、SSE 切节点 `epoch` 防竞态与重连保活当前会话、`GET /runs` 子代理运行态补全、WebAudio 真流式 PCM TTS 播放、`file://` 图片与文档/视频附件点击预览、Tauri 退出保护与桌宠悬浮窗就绪握手、桌宠绑定按 `nodeId` 物理隔离、`Escape` 仅限聊天无弹窗态、多选+自定义合并提交与抓包自动拉取请求体导出。
- **桌面端工作环境对齐 ADR-0003 与跨端 Linux 容器管理**：
  - `WorkEnvSection` 彻底移除已废弃的「全局共享容器 / 宿主机原生终端」死开关，改按节点 `WorkEnvCapability.supportsContainer` 动态展示宿主机能力档案或完整 Linux 容器状态；
  - `MioBackendClient` 补齐 6 个 `/api/v1/linux-env*` 客户端方法并新增内联容器管理面板（`WorkEnvContainerPanel`），桌面端连接手机节点时可直接查看镜像/路径/实时进度并就地安装、重装或卸载 PRoot 容器；
  - `WorkEnvFilesPanel` 订阅 `workenv`/`linux_env` SSE 刷新，未安装容器收到 404 时静默落「暂无」空态并收起文件写入口。
- **Rust 核 WorkEnv 全量对齐（4 项差距闭环）**：
  - 容器节点 `WorkEnvStore` 文件视图（列表/读取/统计/导出 ZIP）经 `LinuxEnvBackend::container_rootfs_dir` 严格指向已安装容器的 `envs/<id>/rootfs/`（未安装返 404/0 统计，绝不回落空 `files/`），并全线改用 `symlink_metadata` 防软链越界与目录环；
  - `runner/mod.rs` 目录优先级改回 `Workspace` 永远优先于 `WorkEnv`，彻底移除 `runner/ports.rs` 中误杀 `workenv_shell` 的废弃 `nativeShell=false` 拦截；
  - 新增 `HostFsBackend` 平台插槽与 Android JNI 桥，对齐手机默认工作目录（授权后 `/storage/emulated/0/Mio`）及 `/api/v1/workenvs/fs/*` 手机存储/Shizuku/Root 目录根；
  - 拆分 `shell_tools.rs` 补齐 Android `adb`（Shizuku）/ `root`（su）特权执行轨（严格沙箱下禁止特权轨绕过），并在 `target="container"` 未绑 `workenvId` 时明确报错防串容器。

### Changed
- **项目管理与文档体系重置**：全面退役旧 `design/` 目录（历史档案保留于 Git），按行业通用 Monorepo 标准建立根目录 `docs/`（`architecture/`、`specs/`、`adr/`、`guides/`、`plans/`）、`ARCHITECTURE.md`、`CHANGELOG.md` 与 `examples/plugins/`，并将 `AGENTS.md` / `CLAUDE.md` 收口为精简总入口。
- **新增文档与跨端契约机器门禁**：落地 `tools/check_docs_and_contracts.py` 与 Gradle `docGate` / `contractGate`，机械校验权威文档结构、源码锚点零断链及 Rust / JVM / Desktop 三方能力词典与 SSE 作用域逐字一致。
- **确立核心 ADR 基线**：从当前真实源码从零起草 `ADR-0001` 至 `ADR-0006`，明确双核同协议、三端 UI 全能力共集、工作区/工作环境解耦与 OS 沙箱、单轨时间线与 SSE Delta、多节点四层隔离、开放插件 1.0.0 与 SEP-2640 技能标准。
