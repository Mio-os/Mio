# Mio 模块与核心入口地图

> 最后核对：2026-12-15 · 模块清单权威源：`settings.gradle.kts` / `core-rs/Cargo.toml` · 依赖红线：`./gradlew architectureBoundaryGate`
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
├── core/                     # 领地 1：24 个纯 JVM / KMP 无头共享真核（零 Android/UI/DataStore）
├── core-rs/                  # 下一代全平台全异步 Rust 真核 Workspace（含 AGENTS.md；crates/ 12 公共 Crate + platforms/ 平台插头）
├── desktop/                  # 桌面三端共用壳（含 AGENTS.md；Win/macOS/Linux，Tauri 2 + TS + React，Sidecar 托管 mio-server-rs）
├── client/                   # 领地 2：10 个跨端表现层与本机偏好模块（:server 禁依赖）
├── platform/android/         # 领地 3：9 个 Android 宿主机适配插头（含 rustcore JNI 嵌入桥）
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

## 3. 领地 1：`core/*`（24 模块，纯 JVM / KMP 无头共享真核）

### 3.1 契约与跨端协议
| 模块 | 职责 | 关键入口 |
|---|---|---|
| `:core:model` | 纯领域模型与轻量数据结构（零内部模块依赖） | `ChatMessage.kt`、`ChatMessagePart.kt`、`cache/WeightedLruCache.kt` |
| `:core:comfy` | ComfyUI 工作流图纯模型与解析协议 | `core/comfy/` |
| `:core:domain` | 全平台统一总出口门面 `MioApi`（7 领域子门面）、仓库接口、单轨显式提示词管线（`prompt/` + `BuiltinMacroProviders.kt`）、`ChatSelection`、节点隔离契约与运行端口 | `api/MioApi.kt`、`repository/`、`prompt/pipeline/PromptBuilder.kt`、`prompt/macro/BuiltinMacroProviders.kt`、`remote/NodeStorageLayout.kt` |
| `:core:server-api` | Client-Server 共享 DTO、`ServerEvent` SSE 信封与 `PartPatchCodec` | `ServerProtocol.kt`、`ServerEvents.kt`、`PartPatchCodec.kt` |

### 3.2 持久化、网络与业务仓储
| 模块 | 职责 | 关键入口 |
|---|---|---|
| `:core:database` | KMP（Android + JVM）Room 2.8.5 五库统一清洁 v1 基线与 `BundledSQLiteDriver`（`mio.db` 19 表 `identityHash = 27d37e75...` 与 Rust `mio-db` 100% 字节级互通） | `MioDatabase.kt`、`UsageDatabase.kt`、`RuntimeDatabase.kt` |
| `:core:knowledge` | KMP 独立 `knowledge.db`、FTS4/CJK、切块嵌入与 `search_knowledge` | `core/knowledge/`（含模块 `CLAUDE.md`） |
| `:core:memory` | KMP 独立 `memory.db`、三层记忆整理与显式记忆工具 | `core/memory/` |
| `:core:session` | Append-only JSONL 会话事件日志与内容寻址 Prompt 快照 | `SessionRecorder.kt`、`FileSessionLogSource.kt` |
| `:core:backup` | 纯 JVM 标准无加密 ZIP v3 全库备份（`wal_checkpoint(TRUNCATE)` 一致性快照）与启动对账状态机 | `RestoreReconciler.kt`、`DbSnapshot.kt` |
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
| `:core:remote` | `MioClient`（继承 `MioApi`）单总插座、`BackendRouter` 热切、远端流注册表、L2 SWR 仓与 `RemoteSessionHub` | `MioClient.kt`、`BackendRouter.kt`、`RemoteFlowRegistry.kt`、`RemoteNodeSnapshotStore.kt`、`RemoteSessionHub.kt` |
| `:core:assembly` | 跨平台内核总装配单源与本机/默认双绑定助手（供 `:app`、`:mio_server`、`:server` 共用） | `DesktopNodeRuntime.kt`、`KoinLocalBindingHelpers.kt`、`MioClientKoinBindings.kt`、`embeddedMioClientFromKoin` |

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

## 5. 领地 3：`platform/android/*`（9 模块，Android 宿主机适配插头）

| 模块 | 职责 |
|---|---|
| `:platform:android:repository-android` | Keystore 密钥库、`AndroidSyncMirrorPrefs`、`ContentResolver` 与 Android 媒体探测 |
| `:platform:android:tools-android` | Android 无界面 WebView 抓页、Google Lens 与 `AndroidMediaCodec` |
| `:platform:android:knowledge-android` | NDK / CMake USearch JNI 向量检索引擎 |
| `:platform:android:plugin-android` | Jetpack `JavaScriptEngine` 跨进程 V8 沙箱与常驻池 |
| `:platform:android:workenv-android` | `arm64-v8a` `jniLibs`（proot / rg）、外部存储权限网关与容器装配 |
| `:platform:android:browser` | Android 多标签 WebView `BrowserSession` 与浮窗浏览器 |
| `:platform:android:mobile` | 无障碍树瘦身、MediaProjection 视觉截屏、Root 分级后台虚拟副屏（`VirtualDisplayPolicy`/`VirtualDisplayBridgeMain`/`VirtualDisplayController`）、Shizuku ADB 通道与 `mobile_*` 工具 |
| `:platform:android:audio` | Android 录音、WAV 封装与分段 TTS 播放 |
| `:platform:android:rustcore` | Android `arm64-v8a` 16KB 对齐 `libmio_ffi.so` JNI 加载壳、5 项宿主机能力桥（Keystore / WebView / Device / V8 Sandbox / WorkEnv & 严格 PRoot 沙箱规格桥 `AndroidProotSandboxBridge`）与嵌入式 Rust 服务生命周期管理 |

---

## 6. Android 业务页面：`feature/*`（25 模块，禁止互依赖）

- **主聊天与首页**：`:feature:chat`（核心入口 `ChatGenerationHost.kt` / `ChatTimelineStore.kt` / `ChatSessionManager.kt` / `pipeline/ChatPresentationPipeline.kt` / `viewstate/SavedScrollStore.kt` / `ChatScreen.kt`）、`:feature:home`、`:feature:pets`
- **模型、助手与提示词资产**：`:feature:provider`、`:feature:assistant`、`:feature:preset`、`:feature:regex`、`:feature:skill`
- **能力与创作**：`:feature:tools`、`:feature:workenv`、`:feature:browser`、`:feature:knowledge`、`:feature:memory`、`:feature:automation`、`:feature:voice`、`:feature:imagegen`、`:feature:videogen`、`:feature:creation`
- **系统设置、数据与诊断**：`:feature:settings`、`:feature:globalconfig`、`:feature:userprofile`、`:feature:datadetails`、`:feature:datamanage`、`:feature:netcapture`、`:feature:logcat`

---

## 7. 全异步 Rust 无头真核：`core-rs/*`（12 公共 Crate + `platforms/` 平台插头）

### 7.1 公共无头核心：`core-rs/crates/*`（12 Crate，零平台分支）

| Crate | 职责 | 关键入口 |
|---|---|---|
| `mio-model` | 领域模型、`PartPatch` 增量补丁、`ServerEvent` SSE 信封、18 项标准 `capabilities` 词典（含 `sandbox`）、`SandboxMode` / `SandboxNetworkPolicy`、MCP Prompts/Resources 与 Shadow-Git 快照 DTO | `chat.rs`、`part_patch.rs`、`protocol.rs`、`prompt.rs`、`tools.rs`、`knowledge.rs`、`ops.rs`、`mcp_ext.rs` |
| `mio-db` | Bundled SQLite 与 Room `MioDatabase` v1 精确 19 表 + `room_master_table` 100% 互通（含 `automation_task`/`creation_profile`/`video_task`、`VOICE` 语音供应商互通与历史脏行开库自愈）、SHA-256 溢出分片、`enc:v1:` AES-256-GCM 密钥编解码与异步阻塞隔离 | `schema.rs`、`extras.rs`、`blob_store.rs`、`cipher.rs`、`entities.rs`、`messages.rs`、`messages_write.rs`、`presets.rs`、`sessions_db.rs`、`voice_profiles_db.rs`、`tools.rs` |
| `mio-llm` | 四协议全异步流式引擎（OpenAI / Responses / Claude / Gemini，含 `pause_turn`、思考签名拼接、Claude `temperature` 冲突剔除与全局 `WireLogObserver`）、统一出站抓包客户端（`traced_http.rs`，自动捕获全方法 `GET`/`POST`/`PUT`/`DELETE`/`HEAD` 并脱敏查询串与敏感头）、去重线协议请求头与真实 HTTP 抓包脱敏（`wire_trace.rs`）、远端 `/embeddings`（支持 `EmbeddingInputType::Passage/Query` 适配 NVIDIA NIM/Gemini 非对称模型）& `/rerank`、生图/ComfyUI 鉴权轮询/视频/ASR+TTS 多模态 HTTP 管线 | `client.rs`、`traced_http.rs`、`wire_trace.rs`、`embeddings.rs`、`multimodal.rs`、`multimodal_comfy.rs`、`retry.rs`、`format/{openai,responses,claude,gemini}.rs` |
| `mio-prompt` | 单轨显式预设编译管线、3 套内置预设模板、递归宏引擎、`fancy-regex` 显示正则与四门禁压缩规划 | `preset.rs`、`builtin_presets.rs`、`macro_engine.rs`、`builder.rs`、`regex_engine.rs`、`compression.rs` |
| `mio-tools` | 25 标准组与 JVM 一字不差工具注册/目录/描述覆写（含 `code_exec`）、跨平台统一 OS 沙箱槽位（`SandboxExecutor` + Fail-Closed 门禁 `sandbox.rs`）、Shadow-Git 回合代码快照（`checkpoint.rs`，默认关闭按需开启、跳过 >5 MiB 与二进制媒体且回滚绝不误删、保留最近 30 条自动修剪）、子代理独立 Git Worktree 隔离管理（`worktree.rs`）、会话按需工具揭示（`ToolRevealRegistry`）、平台插槽（`BrowserBackend`/`DeviceBackend`/`JsSandboxBackend`/`PlatformAdapters`）、12 件 `browser_*` 壳与 Playwright 风格语义定位器、18 件 `device_*` 壳、`workenv_apply_patch`/ZIP 导出、`search_tools`、`skill`/`skill_list`、`todo_write`/`todo_read`/`ask_user_question`/`present`、文件流式读取/搜索/OS 感知终端与审批、MCP（含 `prompts/list`、`prompts/get`、`resources/list` 与 **SEP-2640 Skills over MCP** `mcp_skills.rs`：`skills/list`、`skills/get`、`resources/directory/read`、SHA-256 校验读文件）/技能、`web_search`/`url_content` 及垂直搜索 | `registry.rs`、`sandbox.rs`、`checkpoint.rs`、`worktree.rs`、`reveal.rs`、`platform.rs`、`browser_tools.rs`、`browser_action_tools.rs`、`browser_helpers.rs`、`browser_locator.rs`、`device.rs`、`device_tools.rs`、`patch_git.rs`、`search_tools.rs`、`skill_tools.rs`、`workenv_files.rs`、`search.rs`、`process.rs`、`interaction.rs`、`mcp.rs`、`mcp_skills.rs`、`mcp_transport.rs`、`skills.rs`、`workspace.rs`、`web_search.rs`、`web_grab.rs`、`vertical_search_tools.rs`、`google_tools.rs` |
| `mio-knowledge` | 独立 `knowledge.db`（FTS5 BM25 + 余弦向量 RRF 混合检索）与 `memory.db` 两层记忆（原子乐观锁 + 四宏池） | `chunker.rs`、`knowledge_db.rs`、`memory_db.rs`、`memory_format.rs`、`tools.rs` |
| `mio-session` | Append-only JSONL 轨迹账本、SHA-256 gzip Prompt 快照、步级检查点、离线回放与评测引擎（`eval.rs`）、标准无加密 ZIP v3 备份（`VACUUM INTO` 原子 WAL 合并 + `quick_check` + Room `identityHash` 校验）、网络日志与 Flow Tap 256 槽遥测中枢 | `jsonl_log.rs`、`snapshot_store.rs`、`checkpoint.rs`、`eval.rs`、`backup.rs`、`network_log.rs`、`flow_hub.rs` |
| `mio-plugin` | 严格开放标准 **Agent Plugins 1.0.0** 解析器（`agent_plugin.rs`：`plugin.json` + `skills/` + `mcp.json` + `com.mine.mio/extension.json`，零旧版 `manifest.json` 兼容）、三档安装期风险围栏（含 `mcp.json` `stdio`/`http` 评级）、**内嵌常驻 `rquickjs`（0.15）跨端零外部依赖 JS 引擎**（64 MiB 堆上限 + `Instant` 中断超时 + 隔离池）、受控 **QuickJS Code Mode** 一次性隔离求值器（`code_mode.rs`）、全量 `mio.*` 异步宿主协议与细粒度域名白名单（`http:domain` / `ws:domain`）、托管 WebSocket 中心（`ws_hub.rs`）、统一信号灯守护与每插件 FIFO 串行调度（`daemon.rs`）、UI 静态资源服务 | `agent_plugin.rs`、`manifest.rs`、`store.rs`、`quickjs_engine.rs`、`code_mode.rs`、`host_bridge.rs`、`preamble.rs`、`ws_hub.rs`、`daemon.rs`、`sandbox.rs` |
| `mio-agent` | 纯异步 `AgentLoop`（KV 前缀锁定 + 步边界 Steer 插话 + **Doom-Loop 死循环熔断器** `doom_loop.rs`）、28 信号对齐 JVM 的 `AgentHookBus`、三档 `SessionInbox` 与 `RoundStreamApplier` | `loop_runner.rs`、`doom_loop.rs`、`hooks.rs`、`inbox.rs`、`stream_applier.rs`、`ports.rs` |
| `mio-kernel` | 每会话独立 Tokio Actor 调度与目标自动续跑、冷启动幂等播种、真 LLM 上下文压缩（含 `pinned_ids` 与 `precompact` 非破坏裁剪）、平台插槽装配、全量 `KernelPluginHost`（`plugin_host.rs` / `plugin_host_helpers.rs`）与统一信号灯观察桥（`plugin_bridge.rs`）、4 合 1 统一渐进式技能目录（`unified_skills.rs`：内置 25 组 `skill://builtin/*` + 本地 + 插件 + 远端 SEP-2640 MCP）、受控 QuickJS Code Mode 工具（`code_mode_tool.rs`：`code_exec`）、工作区 `.mio/hooks.json` SHA-256 零信任门（`workspace_hooks.rs`）、Shadow-Git 按需快照与回滚、子代理 Git Worktree 隔离（`isolation: "worktree"`）、WorkEnv 绑定与严格沙箱门禁、MCP OAuth 2.1/Prompts/Resources/SEP-2640 Skills（`mcp_oauth.rs` / `mcp_runtime.rs`，自动合并已启用插件 `mcp.json`）、视频/ComfyUI 后台异步轮询执行器、自动化 `ROUNDS`/时区/执行模式、无损上下文视图与 >16k 工具输出外置回查、媒体创作隔离与 Cloudflare R2 S3v4 读写删闭环、子代理/定时/视频/Vercel/应用配置公共工具全量注册 | `lib.rs`、`actor.rs`、`bootstrap.rs`、`compressor.rs`、`kernel_sessions.rs`、`kernel_ops.rs`、`runner/{mod,ports,stream,target,ext_tools,flow_probes}.rs`、`unified_skills.rs`、`code_mode_tool.rs`、`plugin_host.rs`、`plugin_host_helpers.rs`、`plugin_bridge.rs`、`workspace_hooks.rs`、`mcp_oauth.rs`、`mcp_runtime.rs`、`context_view_tools.rs`、`job_goal_tools.rs`、`agent_tools.rs`、`schedule_tools.rs`、`video_vercel_tools.rs`、`appconfig_tools.rs`、`knowledge_ops.rs`、`memory_extractor.rs`、`creation.rs`、`creation_profiles.rs`、`creation_profile_io.rs`、`creation_workers.rs`、`creation_http.rs`、`node_stores.rs`、`node_helpers.rs`、`subagent.rs`、`automation.rs`、`media.rs`、`r2_media.rs` |
| `mio-server` | Axum HTTP/SSE 服务端（`mio-server-rs`，支持 `--port 0 --ready-json` Sidecar 握手）与离线评测 CLI（`mio-eval`）、1024 槽 `ServerEventBus`、全量 `/api/v1/*` 路由（含工作区 `.mio/hooks.json` 零信任、会话 Shadow-Git 快照回滚、MCP `prompts`/`resources`/SEP-2640 `list-skills`/`get-skill`/`read-directory`/`read-skill-file`、统一技能目录 `/skills/catalog`）与 300+ 全量端到端测试套件（含 `standards_2026_e2e.rs`） | `main.rs`、`bin/mio_eval.rs`、`config.rs`、`lib.rs`、`event_bus.rs`、`routes/{core,sessions,assets,workenv,workenvs_full,files,host_fs,knowledge_memory,ops,automations,plugins,creation,mcp_runtime,sync,runtime,observability}.rs` |
| `mio-ffi` | 移动端同进程直嵌（`EmbeddedMioServer`，启动自动 `reconcile_plugins`）、Android JNI 符号导出（`android_jni.rs`，16KB 页对齐 `libmio_ffi.so`）与跨语言 C-ABI 薄壳 | `core-rs/crates/mio-ffi/src/{lib,android_jni}.rs` |

### 7.2 平台私有适配插头：`core-rs/platforms/*`（与根目录 `platform/<os>/*` 对称）

| 目录 / Crate | 职责 | 关键入口 |
|---|---|---|
| `platforms/android`（`mio-platform-android`） | Android 专属 Rust 平台插头：单通道 `AndroidBridgeDispatcher` 对接 Kotlin Keystore、WebView 浏览器、18 件设备操控、严格 PRoot 沙箱执行器（`sandbox_bridge.rs`，Fail-Closed 零宿主机回退）、PRoot Linux 容器管理与真实能力桥（`linux_env_bridge.rs`）、Jetpack V8 JS 沙箱与 `workenv.proot` 动态能力 | `lib.rs`、`device_bridge.rs`、`sandbox_bridge.rs`、`linux_env_bridge.rs` |
| `platforms/desktop`（`mio-platform-desktop`） | 桌面三端（Windows / macOS / Linux）通用平台插头：Linux `bwrap` + 原生内核 **Landlock LSM**（`landlock` 0.4，零外部二进制依赖）& macOS Seatbelt 沙箱执行器（`unix_sandbox.rs`）、`tokio-tungstenite` 持久长连接 CDP 浏览器（无头/`reveal` 可见窗、标签页真实激活、Cookie 读写清除、Shadow DOM 视觉光标与 `Input.dispatchMouseEvent` 真实可信点击、持久化 `<data_dir>/browser_profile`、`stderr`+`DevToolsActivePort` 秒级启动、退出码 `21` 孤儿配置锁探测/精准回收与进程树清理），并在 Windows 编译目标下自动挂载 `mio-platform-windows`（AppContainer 主力 + Low-IL 兜底）与 DPAPI 主密钥保护器 | `lib.rs`、`unix_sandbox.rs`、`cdp_browser.rs`、`cdp_ops.rs`、`cdp_process.rs`、`cdp_guard.rs`、`cdp_cursor.rs` |
| `platforms/windows`（`mio-platform-windows`） | Windows 专属纯原生 Win32/COM 平台插头（零 PowerShell 冷启）：**免管理员真 AppContainer 读写双封锁 OS 沙箱**（`appcontainer.rs` + `sandbox.rs`：`CreateAppContainerProfile` + `PROC_THREAD_ATTRIBUTE_SECURITY_CAPABILITIES` + `internetClient` 动态网络开关 + 仅对 `sandbox_root` 授 DACL，Low-IL 退居兜底 + Job Object 闭环）、Win32 Job Object（`KILL_ON_JOB_CLOSE`）、`PrintWindow` 后台遮挡窗截屏、`IUIAutomation` 不抢焦操作、`PostMessageW` 后台键鼠、Per-Monitor DPI V2 截屏、`SendInput` 键鼠、可见窗口/进程管理、无损剪贴板及 DPAPI `CryptProtectData` 主密钥封装（非 Windows 目标零开销空编） | `lib.rs`、`appcontainer.rs`、`sandbox.rs`、`job.rs`、`background.rs`、`uia.rs`、`screenshot.rs`、`input.rs`、`apps.rs`、`clipboard.rs`、`dpapi.rs`、`dpi.rs` |

---

## 8. 桌面端三端共用薄壳：`desktop/src/*`（11 道机械门禁 `scripts/check-gates.mjs`）

| 分层 / 目录 | 职责 | 关键入口 |
|---|---|---|
| `designsystem/` | 桌面端零业务设计系统唯一派发源（主题/M3 HCT、表面包、墨水渐变、图标/品牌 SVG、`CardGroup`/`ListRow`/`MasterDetailLayout`/`DetailPanelHeader`/`SettingsSubTabs`/`ContentReveal`） | `index.ts`、`theme/{surfaceEngine,inkEngine,presets,m3Generator}.ts`、`components/{MasterDetailLayout,DetailPanelHeader,SettingsSubTabs,CardGroup,ListRow,Button,FormControls,ConfirmDialog}.tsx`、`icons/{AppIcons,providerBrandAssets}.ts` |
| `api/` + `store/` + `shared/` | 单总插座 HTTP/SSE 客户端、按 `nodeId` 物理隔离的状态仓与重置总线、工具/头像/节点无业务公共辅助 | `api/{httpMioClient,mioClient,capabilities}.ts`、`store/{nodeStore,navStore,chatStore,nodeScopeReset,preferencesStore,themeStore}.ts`、`shared/{tools/localToolMeta,node/DisconnectedCard}.ts` |
| `shell/` | 壳层总装与路由唯一注册表（对齐 Android `:app`，平级组装 16 个 `features/*` 模块；设置树严格两级 5 大分组） | `AppShell.tsx`、`routeRegistry.ts`、`SettingsPage.tsx`、`SettingsTreeNav.tsx`、`TopChromeBar.tsx` |
| `features/*`（16 平级业务模块，禁互依赖、设置域零编辑弹窗） | 顶层工作台：`chat`、`pets`、`home`、`creation`；设置与业务域：`settings`（颜色模式/偏好设置 5 分层/全局配置/服务器节点）、`assistant`（助手主从）、`provider`（5 渠道提供商主从）、`prompts`（提示注入预设/正则主从）、`tools`（工具集合 4 分段二次分栏）、`knowledge`、`skill`、`memory`、`automation`、`workenv`、`data`（备份/媒体 R2）、`debug`（网络抓包/运行日志） | 各模块入口 `XxxSection.tsx` / `XxxPage.tsx`（详见 `shell/SettingsPage.tsx` 总装表） |
