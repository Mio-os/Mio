# Mio 模块与核心入口地图

> 最后核对：2026-12-10 · 模块清单权威源：`settings.gradle.kts` / `core-rs/Cargo.toml` · 依赖红线：`./gradlew architectureBoundaryGate`
>
> 按 [docs-rules.md](../claude/docs-rules.md) §6 规范，本文件仅维护**仓库顶层结构、全部 Gradle 模块职责与核心入口路径**，不再手工维护数千行逐文件细账；具体文件以源码树为准。

---

## 1. 仓库顶层结构

```text
MineChat/
├── CLAUDE.md                 # 全局工程铁律与渐进披露导航（AGENTS.md 为指向它的符号链接）
├── settings.gradle.kts       # 全部 Gradle 模块唯一清单
├── build.gradle.kts          # 根构建、lineGate 与 architectureBoundaryGate 机械门禁
├── app/                      # Android 可执行宿主薄壳（含 :app:baselineprofile）
├── server/                   # 独立无头服务端发行壳（mio-server，现役 JVM 版）
├── core/                     # 领地 1：25 个纯 JVM / KMP 无头共享真核（零 Android/UI/DataStore）
├── core-rs/                  # 下一代全平台 Rust 真核 Workspace（12 Crate，与 core/ 协议对齐、逐步接力）
├── desktop/                  # Windows/macOS 桌面端（Tauri 2 + TypeScript + React）
├── client/                   # 领地 2：10 个跨端表现层与本机偏好模块（:server 禁依赖）
├── platform/android/         # 领地 3：8 个 Android 宿主机适配插头
├── feature/                  # 25 个 Android 业务页面模块（禁止 feature 间互依赖）
├── keystore/                 # 本地签名密钥（.gitignore 排除，绝不入库）
└── design/
    ├── claude/               # 规则与红线详版（architecture / ui-rules / ops / docs-rules）
    ├── docs/                 # 唯一现态活文档真相源（含 README.md 与 adr/ 决策录）
    ├── filetree/FILETREE.md  # 本文件（模块与核心入口地图）
    ├── Logs/                 # 按月变更日志（YYYY-MM.md）与历史归档
    ├── archive/              # 一次性审计与历史归档（不作现态依据）
    └── 功能/                 # 冻结的历史功能方案档案（不作现态依据）
```

---

## 2. 双发行壳

| 模块 | 职责 | 关键入口 |
|---|---|---|
| `:app` | Android 应用薄壳：Koin DI 装配、Nav3 路由组装、流体云通知、后台保活与节点注册表 | `MioApp.kt`、`di/AppModules.kt`、`di/BackendRouterModule.kt`、`navigation/AppNavDisplay.kt`、`notify/AgentLiveUpdateCoordinator.kt` |
| `:app:baselineprofile` | Android 冷启动 AOT Baseline Profile 采集与基准测试 | `app/baselineprofile/` |
| `:server` | 独立无头服务端命令行发行壳（`mio-server`），复用 `core:assembly` 启动 HTTP/SSE 服务 | `ServerCli.kt` |

---

## 3. 领地 1：`core/*`（25 模块，纯 JVM / KMP 无头共享真核）

### 3.1 契约与跨端协议
| 模块 | 职责 | 关键入口 |
|---|---|---|
| `:core:model` | 纯领域模型与轻量数据结构（零内部模块依赖） | `ChatMessage.kt`、`ChatMessagePart.kt`、`cache/WeightedLruCache.kt` |
| `:core:comfy` | ComfyUI 工作流图纯模型与解析协议 | `core/comfy/` |
| `:core:domain` | 仓库接口、单轨显式提示词管线（`prompt/` + `BuiltinMacroProviders.kt`）、`ChatSelection`、节点隔离契约与运行端口 | `repository/`、`prompt/pipeline/PromptBuilder.kt`、`prompt/macro/BuiltinMacroProviders.kt`、`remote/NodeStorageLayout.kt` |
| `:core:server-api` | Client-Server 共享 DTO、`ServerEvent` SSE 信封与 `PartPatchCodec` | `ServerProtocol.kt`、`ServerEvents.kt`、`PartPatchCodec.kt` |
| `:core:a2ui` | A2UI 协议流分裂与信封愈合器（独立可删位） | `A2uiStreamSplitter.kt`、`A2uiEnvelopeReader.kt` |

### 3.2 持久化、网络与业务仓储
| 模块 | 职责 | 关键入口 |
|---|---|---|
| `:core:database` | KMP（Android + JVM）Room 2.8.5 五库定义与 `BundledSQLiteDriver`（`mio.db` v3 / `runtime.db` v2，正式迁移） | `MioDatabase.kt`、`UsageDatabase.kt`、`RuntimeDatabase.kt` |
| `:core:knowledge` | KMP 独立 `knowledge.db`、FTS4/CJK、切块嵌入与 `search_knowledge` | `core/knowledge/`（含模块 `CLAUDE.md`） |
| `:core:memory` | KMP 独立 `memory.db`、三层记忆整理与显式记忆工具 | `core/memory/` |
| `:core:session` | Append-only JSONL 会话事件日志与内容寻址 Prompt 快照 | `SessionRecorder.kt`、`FileSessionLogSource.kt` |
| `:core:backup` | 纯 JVM `.mcb` 加密/明文全库备份与启动对账状态机 | `RestoreReconciler.kt` |
| `:core:network` | 纯 JVM LLM 流式协议适配、模型目录、嵌入/精排、语音/图/视频生成与抓包 | `core/network/` |
| `:core:repository` | 纯 JVM 全量领域仓库实现、Mapper 与文件 AES 密钥封装 | `repositoryCoreModule` |

### 3.3 Agent 内核、执行引擎与能力底座
| 模块 | 职责 | 关键入口 |
|---|---|---|
| `:core:agent` | 纯 JVM `AgentLoop`（回合/步/工具循环）、`AgentInbox` 与全生命周期钩子 | `AgentLoop.kt`、`orchestrate/TurnPipelines.kt` |
| `:core:kernel` | 会话串行调度壳（`AgentKernel`、`SessionSlot`、`FileKernelStore`） | `AgentKernel.kt`、`KernelApi.kt` |
| `:core:runtime` | 进程级 `AgentRuntime`、命令/查询、审批交互、子代理监督与 `HeadlessBootstrap` | `AgentRuntime.kt`、`HeadlessBootstrap.kt` |
| `:core:automation` | 定时与轮次自动化触发、派发与运行台账 | `core/automation/` |
| `:core:tools` | 纯 JVM 工具目录/分发器、MCP 客户端、本地工具集（含 5 工具统一 `appconfig`）、HTTP 抓页与权限分类 | `ToolDispatcherImpl.kt`、`local/appconfig/AppConfigTools.kt`、`permission/ShellCommandClassifier.kt` |
| `:core:workenv` | 跨平台工作区文件/搜索/补丁/终端进程引擎与 OS 沙箱槽位 | `core/workenv/`（含模块 `CLAUDE.md`） |
| `:core:device` | 跨平台设备能力抽象契约 | `core/device/` |
| `:core:plugin` | 纯 JVM 插件引擎、三档围栏安装门、`NodeJsSandboxEngine` 与白名单 RPC 桥 | `PluginManager.kt`、`NodeJsSandboxPool.kt` |
| `:core:skill` | 全局/项目 `SKILL.md` 解析、仓库与显式技能工具 | `core/skill/` |
| `:core:browser-core` | 跨平台 `BrowserBackend`、12 件 `browser_*` 工具与无头 CDP 引擎 | `BrowserBackendRouter.kt`、`CdpBrowserBackend.kt` |

### 3.4 跨端传输与统一总装配
| 模块 | 职责 | 关键入口 |
|---|---|---|
| `:core:server` | Ktor CIO HTTP/SSE 服务端、`ServerAuth`、`ServerEventBus`（1024 槽续传）与全路由 | `MioServerApp.kt`、`ServerEventBus.kt`、`routes/` |
| `:core:remote` | `MioClient` 单总插座、`BackendRouter` 热切、远端流注册表、L2 SWR 仓与 `RemoteSessionHub` | `BackendRouter.kt`、`RemoteFlowRegistry.kt`、`RemoteNodeSnapshotStore.kt`、`RemoteSessionHub.kt` |
| `:core:assembly` | 跨平台内核总装配单源（供 `:app`、`:mio_server`、`:server` 共用） | `DesktopNodeRuntime.kt`、`embeddedMioClientFromKoin` |

---

## 4. 领地 2：`client/*`（10 模块，跨端共享表现层与本机偏好）

| 模块 | 职责 | 关键入口 |
|---|---|---|
| `:client:designsystem` | 主题/MCU 色彩/字体/尺寸、公共组件（`EntityCard`/`SettingsPage`/`EditorTextField`）、`AppIcons` 与品牌 SVG | `component/`、`theme/`、`icon/AppIcons.kt`、`assets/icons/` |
| `:client:renderengine` | Vendored `org.intellij.markdown` 解析器与 LaTeX 公式适配层 | `client/renderengine/`（含模块 `CLAUDE.md`） |
| `:client:contentui` | 自有 Markdown/HTML 编译、块级虚拟化与定稿纯文本合批、磁盘/内存缓存与原生内容卡 | `cache/FinalMarkdownDiskStore.kt`、`document/html/`、`render/SettledProseRun.kt` |
| `:client:editor` | 公共分块虚拟化文本编辑器（编码与格式识别） | `client/editor/` |
| `:client:mediaview` | 媒体缩略图、全屏预览、元数据面板与导出 | `client/mediaview/` |
| `:client:websandbox` | 受控 WebView 沙箱底座（富内容 / 插件独立页 / MCP Apps 共用） | `client/websandbox/` |
| `:client:comfyeditor` | ComfyUI 可视化节点画布共享组件 | `client/comfyeditor/` |
| `:client:highlight` | 自研纯 JVM 轻量多语言词法高亮器 | `client/highlight/`（含模块 `CLAUDE.md`） |
| `:client:pets-core` | 纯 JVM 桌宠动画包引擎、2D 物理与行为状态机 | `client/pets-core/` |
| `:client:datastore` | 纯客户端本机 UI 偏好（主题/字体/动效/桌宠/活跃统计）与同步镜像 | `SettingsDataStore.kt`、`StartupMirror.kt`、`ProfileMirror.kt` |

---

## 5. 领地 3：`platform/android/*`（8 模块，Android 宿主机适配插头）

| 模块 | 职责 |
|---|---|
| `:platform:android:repository-android` | Keystore 密钥库、`AndroidSyncMirrorPrefs`、`ContentResolver` 与 Android 媒体探测 |
| `:platform:android:tools-android` | Android 无界面 WebView 抓页、Google Lens 与 `AndroidMediaCodec` |
| `:platform:android:knowledge-android` | NDK / CMake USearch JNI 向量检索引擎 |
| `:platform:android:plugin-android` | Jetpack `JavaScriptEngine` 跨进程 V8 沙箱与常驻池 |
| `:platform:android:workenv-android` | `arm64-v8a` `jniLibs`（proot / rg）、外部存储权限网关与容器装配 |
| `:platform:android:browser` | Android 多标签 WebView `BrowserSession` 与浮窗浏览器 |
| `:platform:android:mobile` | 无障碍树瘦身、MediaProjection 视觉截屏、Shizuku ADB 通道与 `mobile_*` 工具 |
| `:platform:android:audio` | Android 录音、WAV 封装与分段 TTS 播放 |

---

## 6. Android 业务页面：`feature/*`（25 模块，禁止互依赖）

- **主聊天与首页**：`:feature:chat`（核心入口 `ChatGenerationHost.kt` / `ChatTimelineStore.kt` / `ChatSessionManager.kt` / `pipeline/ChatPresentationPipeline.kt` / `viewstate/SavedScrollStore.kt` / `ChatScreen.kt`）、`:feature:home`、`:feature:pets`
- **模型、助手与提示词资产**：`:feature:provider`、`:feature:assistant`、`:feature:preset`、`:feature:regex`、`:feature:skill`
- **能力与创作**：`:feature:tools`、`:feature:workenv`、`:feature:browser`、`:feature:knowledge`、`:feature:memory`、`:feature:automation`、`:feature:voice`、`:feature:imagegen`、`:feature:videogen`、`:feature:creation`
- **系统设置、数据与诊断**：`:feature:settings`、`:feature:globalconfig`、`:feature:userprofile`、`:feature:datadetails`、`:feature:datamanage`、`:feature:netcapture`、`:feature:logcat`
