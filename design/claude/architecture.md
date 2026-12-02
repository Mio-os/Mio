# Mio 架构权威文档

> 本文件 = 架构 / 模块边界 / 依赖方向 / 包结构的**唯一权威详版**（原根 CLAUDE.md §2 + §3 + §10 拆出，2026-09-22）。
> 根 `CLAUDE.md` 只留铁律摘要；改架构 / 加模块 / 动依赖 / 建包前先读本文件。
> ST 四件套接入历史档案见 `design/功能/ST边界/方案.md`（2026-11-08 立法退役，内容冻结保留）。

---

## 1. 产品定位与边界

**Mio 是 Android 上的 Agent Harness。产品边界是「触吾之所触，及吾之所及」。**

- **触吾之所触**。把用户可接触并愿意交给 Agent 的环境接入运行时，例如工作区、知识库和设备上的能力。
- **及吾之所及**。Agent 按用户目标组合工具，在交付的范围内持续执行，读取结果、决定下一步并交付成果。平台赋予 App 的能力是技术前提，用户交付的资源和动作范围是执行依据。

### 1.1 执行主线

用户任务或已配置的触发 → 内核调度 → Agent 回合 → 模型与工具交替执行 → 记录结果与状态投影。聊天是主要交互面，负责呈现运行状态、回复与结果。提示词组装是每步模型请求的一环，SillyTavern 四件套为可编辑提示词层提供参照，角色扮演是使用场景之一。

### 1.2 授权与执行分工

- 设计工具时先写清用户交付的资源和动作。已覆盖的动作应能连续执行。只有需要扩大交付范围、且任务确实需要该能力时，才就新增范围向用户请求授权。
- 同一权限决定归执行入口的一处策略。工具发现和实际调用可以复用该策略，执行器负责按授权解析真实目标、核对当前资源是否仍在同一工作区、处理失败与取消。等待期间授权或目标发生变化时，在产生副作用前核对有效性。新增限制须能指向具体的权限变化、资源边界或执行契约。
- Harness 的会话档位负责工具调用的放行、拒绝和审批。文件只读放行只读调用，自主模式放行常规操作并对危险调用请求批准，完全访问一次授权后放行可用工具的调用。工作区和各能力模块各自决定资源范围、启用状态与系统权限。切换 Harness 档位只改变工具调用的决策。
- 用户配置的定时、后台任务和子代理按自己的运行来源和授权范围执行。开发时由用户操作和验收 UI 的规定见 [ops.md](ops.md) §9，作用域是开发协作。App 内 Agent 的设备工具按产品授权执行。
- **插件与宿主 API 三档围栏（无数据红线）**：凡用户可达的领域数据与能力（含高敏配置、凭据、备份、系统与设备能力）均可经标准 `mio.*` 宿主 API 开放，不设「永远不开放」的数据红线。风险判定集中在安装入口分三档完成：第一级（`STANDARD`）默认无警告放行；第二级（`PRIVACY`）安装弹窗提醒隐私范围；第三级（`HIGH_RISK`）在用户点安装后触发强制二次确认，逐项点名高敏数据与写入控制范围，确认后即按已授范围连续执行。JS 运行于 Jetpack `JavaScriptEngine` 跨进程隔离 V8 沙箱，一切宿主能力必经白名单异步桥与权限门控暴露，无法绕过安装围栏。详版 → [插件宿主 API 平台实现](../docs/插件宿主API实现.md)。

当前档位与逐次审批行为见 [Harness 会话权限实现](../docs/Harness会话权限实现.md)。旧版 ST 接入规则归 [历史方案档案](../功能/ST边界/方案.md)。

### 1.3 模型参数、提示词注入与 Agent 配置

- 温度、采样、最大输出、思考档位和模型原生能力等请求参数由所选模型配置维护，协议适配器处理必填值、编码、历史回传和传输约束。
- 预设描述注入 ChatHistory 的消息内容、角色、位置、顺序和触发方式。预设导入导出、编辑、配置工具及运行输出沿用此数据边界。
- 全局、助手、会话及派生运行的配置继承覆盖执行策略、工具选择和资源引用。模型选择以模型 ID 参与继承和覆盖，生成参数由请求实际选中的模型提供。

---

## 2. 分层架构（强制）

```
Mio/
├── app/          # ① 前端壳（presentation）：DI 装配 + 导航 entryProvider 组装 + 应用级资源
├── feature/      # ② 功能模块（presentation）：每个页面一个 android-library，自持路由 + VM（chat/settings/provider/assistant/datadetails/tools/netcapture/logcat/preset/worldbook/regex/userprofile/knowledge/workenv/memory/skill/home/datamanage/globalconfig/flow/voice/automation）
└── core/         # ③ 核心（business + data + shared，按依赖分层递进）
    ├── model/          #   领域模型（纯 Kotlin · java-library，零 Android 依赖）
    ├── domain/         #   业务：仓库接口 + 提示词管线 + ChatSelection（宏引擎已纯 Kotlin 落地 prompt/macro）
    ├── session/        #   会话事件日志（M0）：append-only JSONL + prompt 快照（内容寻址）+ 读口/写口/记录器，零 Room/Android（见 §12）
    ├── agent/          #   Agent 主循环（M1）：回合/步/工具状态机 + inbox + 五端口，纯 JVM 零 Android（见 §13）
    ├── kernel/         #   运行调度壳（P1）：提交/排队/取消/observe + 运行态落盘恢复，纯 JVM（见 §14）
    ├── runtime/       #   应用级 Agent 用例装配（纯 JVM）：无需打开页面，按领域契约执行并查询
    ├── flow/          #   流程引擎：FlowGraph DAG 链调度 + 校验/归一，每场节点协作 = 一次受限 AgentLoop（纯 JVM）
    ├── database/       #   数据（KMP: android + jvm）：Room 2.8.5 + BundledSQLiteDriver（db/entity/dao + inWriteTransaction，独立不依赖 model）
    ├── datastore/      #   数据（纯 JVM）：datastore-preferences-core 1.2.1 + SyncMirrorPrefs 端口（依赖 model）
    ├── network/        #   数据：网络（纯 JVM：SSE / 远端模型目录 / 嵌入·精排 / 图像·视频 / 语音 / 抓包，媒体编解码走 domain PlatformMediaCodec，依赖 domain+model）
    ├── tools/          #   工具引擎（纯 JVM）：MCP 客户端 + 本地工具组 + HttpWebPageFetcher + Google 共享工具组（含自动取会话图/R2 中转 Lens）+ catalog/dispatcher（依赖 domain+model）
    ├── tools-android/  #   Android 工具适配壳（android-library）：WebGrab WebView 抓页 + AndroidGoogleTools/LensSession + WebViewRelease + AndroidMediaCodec + toolAndroidModule
    ├── browser-core/   #   跨平台浏览器核心（纯 JVM）：统一 BrowserBackend 端口、BrowserBackendRouter、12 件 browser_* 工具、共享 JS 注入资源与 Windows/Linux 无头 Chromium CDP 引擎（含自托管 chrome-headless-shell、CdpWebPageFetcher 与 CdpGooglePlatformDeps）
    ├── browser/        #   Android 浏览器适配壳（android-library，api 暴露 core:browser-core）：全局多标签 WebView BrowserSession 与 AndroidBrowserBackend 适配器
    ├── plugin/         #   插件引擎（纯 JVM）：清单校验 + 跨进程 NodeJsSandboxEngine + 共享 PluginJsRpc 异步白名单桥 + WS 托管 + PluginManager
    ├── plugin-android/ #   Android 插件适配壳（android-library）：Jetpack JavaScriptEngine 跨进程 V8 沙箱（AndroidJsSandboxEngine）与真机 androidTest
    ├── knowledge/      #   知识库引擎（KMP: android + jvm）：RAG 形态 A（独立桶 knowledge.db + FTS4/CJK + AnnEngine 端口 + search_knowledge，见 §5）
    ├── knowledge-android/ # Android 知识库适配壳（android-library）：NDK/CMake USearch JNI + USearchEngine + knowledgeModule
    ├── workenv/        #   AI 工作环境引擎（纯 JVM）：统一路径策略/文件/搜索/后台作业/双轨 Shell 路由 + Windows/Linux 宿主机后端（见 §9）
    ├── workenv-android/#   Android 工作环境适配壳（android-library）：jniLibs（proot/rg）+ AndroidWorkEnvFactory + ExternalStorageAccess + workenvAndroidModule
    ├── audio/         #   录音能力：AudioSource 接口 + AudioRecorder（WAV 封装，纯协程零项目依赖）
    ├── memory/         #   记忆引擎（KMP: android + jvm）：独立 memory.db + 三层文件、来源会话进度、运行摘要和持久变更记录
    ├── device/         #   跨平台设备操控核心（纯 JVM）：统一 DeviceBackend 端口、DeviceBackendRouter（Android/Windows/Linux 无头分流）、Windows 桌面操控后端与 device_* 统一工具集
    ├── skill/          #   技能引擎：全局文件资产 filesDir/skills（Agent Skills 开放标准宽容子集）+ SkillRepository 实现 + skill/skill_list 工具（全文回传显式注入；成品文档 = design/docs/技能实现.md）
    ├── mobile/         #   Android 设备操控适配壳（依赖 core:device）：无障碍服务薄壳 + MobileBridge + MobileCapture + MobileAdb + AndroidDeviceBackend 适配器
    ├── automation/    #   自动化引擎（纯 JVM）：手动、时间、轮次触发 → AutomationOrchestrator → 投递、子代理或内置任务 → run 记录；内置系统任务（记忆沉淀等）经 TaskRunner 接口接入
    ├── contentui/      #   自有内容文档、显现交付、原生组件、选择与布局证据（不持有会话和滚动政策）
    ├── renderengine/   #   渲染引擎：vendored JetBrains/markdown（原包名 + CJK 强调/表格/货币补丁）+ 公式适配层 latex/（huarangmeng/latex，见 §6）
    ├── editor/         #   公共文本编辑器：分块编辑、编码与格式识别、语法着色
    ├── highlight/      #   代码语法高亮：自研轻量词法扫描器（无状态线性扫描 + 每语言一文件；2026-10-05 退役 vendored 树，纯 Kotlin JVM 零依赖，5 门语言；历史见其 NOTICE.md）
    ├── a2ui/           #   A2UI 愈合器（自研独立可删位）：流分裂器 + 信封读取器两纯函数件（哨兵常量住 core:model；官方出 Kotlin Agent SDK 时整删换 adapter，见 §2.1）
    ├── repository/     #   数据（纯 JVM）：全部 domain 仓库实现 + Mappers + LocalFileAesKeyCipher + ImageHeaderProbe + repositoryCoreModule
    ├── repository-android/ # Android 仓储适配壳（android-library）：AndroidSyncMirrorPrefs + KeystoreApiKeyCipher + AndroidProfileKeyVaults + 媒体/定位适配 + repositoryModule
    ├── server-api/     #   跨端协议契约（纯 JVM）：`/api/v1` DTO、`ServerEvent` SSE 信封、`ServerProtocol`、`ServerNodeProfile`（依赖 core:model）
    ├── server/         #   公共无头 HTTP/SSE 服务模块（纯 JVM，Ktor Server CIO）：Bearer Token 鉴权 + 全量资产/运行时/Range 媒体路由 + `ServerRouteContributor` 扩展口（依赖 server-api + domain + model）
    ├── remote/         #   远端节点实现与热切换器（纯 JVM，OkHttp + 单连接 SSE）：全套 `Remote*Repository`/`RemoteAgent*` + `BackendRouter` + `Switchable*` 双实现同契约热切换（依赖 server-api + domain + model）
    ├── assembly/       #   跨平台统一内核装配层（纯 JVM）：收敛全平台共享的 AgentRuntime/TurnHooks、插件引擎与 `mio.*` 宿主 API、共享业务服务与 ToolCatalog、`MioServerServices`、`OkHttpPluginHttpClient`/`WebSocketClient` 及桌面节点总装配（`mioDesktopNodeModules`），零 Android/UI 依赖
    ├── backup/         #   数据备份引擎：三库文件级快照/恢复（Room KMP SQLite + BundledSQLiteDriver）+ .mcb 加密容器 + 恢复状态机（消费面 = feature:datamanage）
    └── designsystem/   #   设计系统（theme/component/icon/assets）
├── server/             #   可执行无头服务端薄壳（纯 JVM `application` · `mio-server`）：CLI 参数/自动 Token 持久化 + 委托 `core:assembly`（`mioDesktopNodeModules`）+ `HeadlessBootstrap` + `MioHttpServer` + 优雅停机
```

### 2.1 职责边界

| 分支 | 放什么 | 禁止 |
|---|---|---|
| `app` | 应用级 DI 装配（Koin `includes` 汇聚 feature module）、导航 entryProvider、Application/Activity、应用级资源（res/） | 写业务规则、直接碰 DB/网络实现、持有 feature 页面 |
| `feature/*` | 每个页面一个模块：Compose 界面 + ViewModel + 自持路由（`navigation/<Name>Route.kt`）+ 自持 DI（`di/<Name>Module.kt`）+ 私有组件 + 本模块 strings.xml | 依赖 app、依赖 data 系实现、写业务规则、feature 间互依赖 |
| `core:model` | 领域模型（ChatMessage / Provider / ModelInfo / ChatStream …） | 依赖任何模块、碰 Context/Android/Room/网络 |
| `core:domain` | 仓库「接口」、助手生命周期用例（assistant/）、工具循环预算（toolloop/）、开场白播种域规则（greeting/）、提示词组装（prompt/pipeline/PromptBuilder）、调试开关同步闸（debug/HttpCaptureGate——拦截器同步栈读不了 suspend/Flow 设置，故做内存快照） | 碰 Context/Room/网络/UI、依赖 data 系实现 |
| `core:session` | 会话事件日志：append-only JSONL + prompt 内容寻址快照 + 读口/写口/记录器（见 §12） | 碰 Room/Android、构成第二真相、日志写入阻塞生成 |
| `core:agent` | Agent 主循环：回合/步/工具状态机 + AgentInbox + AgentPorts 五端口（见 §13） | 碰 Room/Android、实现方在 request 内自行落事件 |
| `core:runtime` | 进程级执行工厂、命令与查询、人工交互、会话变更、后台回投（纯 JVM，零 Android） | 依赖 Android、app、任意 feature、Activity 或 Compose |
| `core:kernel` | 运行调度壳：提交/排队/取消/observe/运行态落盘恢复，执行体经 TurnExecutor 装配（见 §14） | 认识任何业务端口、碰 Android |
| `core:flow` | 流程引擎：FlowGraph DAG 链调度（FlowEngine/Validator/Normalizer），节点协作与历史取段经宿主注入接口 | 碰 Android/UI、绕过 FlowGraphValidator 直跑 |
| `core:audio` | Android 录音、WAV 封装、音频文件解码、ASR/TTS 交互及播放响度。通过域服务复用语音配置与合成。 | 持有界面与 Agent 任务状态 |
| `core:pets-core` | 纯 JVM（`kotlin.jvm` + `java-library`，零 Android/Compose 依赖）桌宠动画包协议与 2D 引擎：`mio-pet-v1` / Codex `pet.json` 自动识别、ZIP 解包、文件仓库、泛型帧模型、2D 物理与三层行为状态机、纯 JVM 帧会话时钟。 | 碰 Android/Bitmap/View/Compose、放 UI |
| `core:automation` | 自动化引擎（纯 JVM，零 Android）：处理任务启停、触发来源和派发，记录运行结果；系统任务经 TaskRunner 接入 | 碰 Android、放 UI、在编排器内实现任务业务 |
| `core:plugin` | 插件引擎核心（纯 JVM，零 Android）：`PluginJsEngine` 抽象 + 跨进程 `NodeJsSandboxEngine` + 共享 `PluginJsRpc` 白名单桥 + manifest 解析校验 + `PluginManager` 安装门 + WS 托管 + 插件工具（`ToolSource.PLUGIN`） | 碰 Android、放 UI、绕过权限白名单暴露未授权桥、绕过安装门直写 plugins 目录 |
| `core:plugin-android` | Android 插件适配壳（`android.library`，依赖 `core:plugin`）：承接 Jetpack `JavaScriptEngine` 跨进程 V8 沙箱（`AndroidJsSandboxEngine`）与真机 `androidTest` | 放 UI、重复实现桥协议与清单校验 |
| `core:database` | KMP（`android` + `jvm`）Room 2.8.5 数据库/实体/DAO + `BundledSQLiteDriver` + 可重入 `inWriteTransaction` + 双端建库装配（实体为纯 Room + String） | 依赖 core:model、在 commonMain/jvmMain 碰 Android、放 UI |
| `core:datastore` | 纯 JVM（`kotlin.jvm`）DataStore 1.2.1 底层读写（`createWithPath`）+ `SyncMirrorPrefs` 端口与首帧镜像逻辑 | 碰 Android、依赖 database/network、放 UI |
| `core:network` | 网络请求（纯 JVM，零 Android）：SSE 流式 + 远端模型目录 + 嵌入/精排 + 图像/视频生成 + 语音 ASR/TTS + 抓包采集；媒体编解码委托 `core:domain/media/PlatformMediaCodec` | 碰 Android、依赖 repository、放 UI |
| `core:tools` | 工具引擎核心（纯 JVM，零 Android）：MCP 客户端 + 本地纯逻辑工具组（含 `HttpWebPageFetcher`、`ReadImageTool`、`google_*` 跨平台共享工具与 `GooglePlatformDeps` 端口、`appconfig`、agent 控制/后台作业/goal/todo/schedule/ask_user/present/检索/生图/视频/moegirl/hanime）+ `WebGrab` 纯逻辑与 classpath `turndown.js` + `toolCoreModule` + ToolCatalog/ToolDispatcher | 碰 Android、依赖 app/feature、放 UI |
| `core:tools-android` | Android 工具适配壳（`android.library`，依赖 `core:tools`）：承接无界面 WebView 抓页（`WebGrabEngine`/`Session`/`ViewFactory`/`Tools`）、`AndroidGoogleTools`/`GoogleLensSession`、`WebViewRelease`、`AndroidMediaCodec` 与 `toolAndroidModule` | 放 UI、重复实现通用工具调度与文本管线 |
| `core:browser-core` | 跨平台浏览器核心（纯 JVM，零 Android）：`BrowserBackend` 端口、`BrowserBackendRouter`、12 件 `browser_*` 工具唯一实现、classpath 共享脚本 `browser-*.js`、自托管 Chromium 运行时（`ManagedChromiumRuntime`）与无头 CDP 引擎（`CdpBrowserBackend`/`CdpWebPageFetcher`/`CdpGooglePlatformDeps`） | 碰 Android、依赖 app/feature、放 UI |
| `core:browser` | Android 浏览器适配壳（`android.library`，`api core:browser-core`）：全局多标签 WebView `BrowserSession`、`AndroidBrowserBackend` 与浮窗共享面板状态，成品见 [Browser Use 实现](../docs/BrowserUse实现.md) | 依赖 app/feature、放 Compose 界面、重复实现工具契约 |
| `core:knowledge` | 知识库引擎核心（KMP: `android` + `jvm`，RAG 形态 A）：knowledge.db 四表 Room + FTS4/CJK（`SQLiteConnection`）+ `AnnEngine` 端口 + 切块/嵌入/余弦检索/精排 + `search_knowledge` 工具 + 两仓库实现 | 依赖 app/feature、在 commonMain/jvmCommonMain/jvmMain 碰 Android、放 UI、碰主库 |
| `core:knowledge-android` | Android 知识库适配壳（`android.library`，依赖 `core:knowledge`）：承接 NDK/CMake USearch JNI、`USearchEngine`、`consumer-rules.pro`、许可证资产与 `knowledgeModule` | 放 UI、碰主库、重复实现切块/FTS/RRF |
| `core:workenv` | 跨平台执行环境核心（纯 JVM，零 Android）：统一路径策略、文件八件套、搜索、后台作业、自适应工具层与 Linux/Windows 宿主机后端；工具准入由 `core:tools` 判定 | 依赖 Android/app/feature、放 UI、碰主库 |
| `core:workenv-android` | Android 工作环境适配壳（`android.library`，依赖 `core:workenv`）：承接 `jniLibs`（proot/rg）、Android 全文件访问网关、`AndroidWorkEnvFactory`、`workenvAndroidModule` 与 `androidTest` 冒烟 | 放 UI、绕过 `core:workenv` 端口另造业务实现 |
| `core:memory` | KMP（`android` + `jvm`）独立 `memory.db`、记忆工具、会话驱动的三层整理及显式记忆宏的数据源 | 在 commonMain/jvmCommonMain/jvmMain 碰 Android、碰主库、隐式注入 |
| `core:mobile` | 手机自动化操控引擎（Mobile use M1+M2+M3）：无障碍服务薄壳 + MobileBridge（enabled 状态流/事件流/**多窗口根**/手势/launch/剪贴板）+ MobileUiTree 瘦身 XML + MobileCapture 视觉通道（MediaProjection 截图回传模型）+ MobileAdb ADB 通道（Shizuku UserService shell uid）+ mobile_* 二十件工具 + MobileStatusRepository 实现 | 依赖 app/feature、放 UI、进 workenv（独立能力面，方案 = design/功能/MobileUse/方案.md） |
| `core:skill` | 技能引擎：全局技能目录 filesDir/skills 文件系统即真相（frontmatter 宽容解析 + 仓库 + skill/skill_list 工具——全文回传显式注入零隐式管线；附属文件读写走 workenv `skills/` 第三根、脚本执行走 workenv_shell 既有审批闸） | 碰 Android、放 UI、新增执行通道、隐式注入 |
| `core:backup` | 数据备份引擎：三库文件级快照/恢复 + .mcb 加密容器 + 恢复状态机（消费面 = feature:datamanage） | 依赖 app、放 UI |
| `core:renderengine` | 渲染引擎：vendored 第三方源码（原包名 `org.intellij.markdown`，可对上游 rebase）+ 自研渲染适配层（`com.mine.mio.core.renderengine` 包；latex/ 公式适配层 = `com.hrm.*` 唯一接触点） | 依赖 app/feature、放 UI、改 vendored 代码原包名、把自研代码混进原包名树、feature 层直接 import `com.hrm.*` |
| `core:contentui` | 自有文档 AST/HTML 编译、显示面显现、串行版本提交、原生内容组件、代码准备、文本注册与布局回执；实现见 `design/docs/内容公共层实现.md` | 依赖 app/feature 或执行、仓库实现；拥有 Run 分组、主列表滚动或 Home 策略 |
| `core:editor` | 公共文本查看与编辑、编码和格式识别，复用高亮与设计系统 | 依赖 app/feature |
| `core:highlight` | 代码语法高亮引擎：**自研轻量词法扫描器**（无状态线性扫描 + 每语言一文件 + 注册表；2026-10-05 整棵删除 vendored highlight.js 移植树并替换为本引擎，历史链路与退役登记 = `core/highlight/NOTICE.md` ②），**包名统一 `com.mine.mio.core.highlight`**，5 门语言（python / xml / json / kotlin / javascript），加语言 = 加文件 + 注册一行（配方见其 CLAUDE.md 第 5 条） | 依赖 app/feature、放 UI、碰 Android/Compose/Koin（纯 Kotlin JVM · java-library）、**引擎/语法引入跨调用共享可变状态**（并发安全靠无状态构造，守卫 = 其并发测试）、**在该模块放配色或渲染功能**（配色归 `core:designsystem/theme/CodeHighlightColors.kt`，token→AnnotatedString 在消费方转换） |
| `core:repository` | 纯 JVM（`kotlin.jvm`）仓库实现层（全部 domain 接口 impl + Mappers + `LocalFileAesKeyCipher` + `ImageHeaderProbe` + `inspectMp4Metadata` + `repositoryCoreModule`，汇聚 database/datastore/network） | 碰 Android/`org.json`、依赖 app、放 UI |
| `core:repository-android` | Android 仓储适配壳（`android.library`，依赖 `core:repository` + `core:database` + `core:datastore` + `core:network`）：承接 `AndroidSyncMirrorPrefs`、`KeystoreApiKeyCipher`、`AndroidProfileKeyVaults`、`AndroidCoarseLocationSource`、`AndroidMediaInspectors` 与 `repositoryModule` | 放 UI、重复实现业务仓储逻辑 |
| `core:server-api` | 纯 JVM 跨端协议契约（`ServerProtocol` / `ApiError` / `ServerInfoResponse` / `ServerEvent` SSE 信封 / `CoreDtos` / `AssetDtos` / `ServerNodeProfile`） | 碰 Android、依赖 domain 实现或网络客户端 |
| `core:server` | 纯 JVM 无头 HTTP/SSE 服务模块（Ktor Server CIO + `ServerAuth` 常量时间 Bearer / 签名媒体 Token + `ServerEventBus` + Core/Runtime/WorkEnv/Knowledge/Memory/Assets/Range Media 路由 + `ServerRouteContributor` 插件口） | 碰 Android、依赖 `core:runtime`/`core:database`/`core:repository`、放 UI |
| `core:remote` | 纯 JVM 远端节点实现与热切换器（`RemoteHttpClient` + `ServerEventStream` 单连接 SSE + 全套 `Remote*` 实现 + `BackendRouter` + `Switchable*` 双实现同契约委托） | 碰 Android、直写本机 Room/DataStore、放 UI |
| `core:assembly` | 跨平台统一内核装配层（纯 JVM，零 Android）：`MioCoreScopes`、`OkHttpPluginHttpClient`/`WebSocketClient`、`sharedAgentRuntimeModule`、`sharedPluginAndSkillModule`、`sharedCoreServicesAndToolsModule`、`sharedServerServicesModule`、桌面节点总装配 `DesktopNodeConfig`/`mioDesktopNodeModules`、正交双模式门面 `DesktopNodeRuntime`（`EMBEDDED` 单进程 / `SERVER` `127.0.0.1` 回环与跨节点互连）、`DesktopServerNodeStore` 与 `defaultServerCapabilitiesFor`，供 `:app`（含 `:mio_server`）、`:server` 及未来全平台节点单源复用 | 碰 Android/UI/feature、写业务规则（只做依赖装配、正交运行时门面与跨平台无头适配） |
| `:server` | 可执行无头服务端薄壳（`application` · `mio-server`）：`ServerCli`（自动生成 32 字节 Token 落 `server.json`）+ 委托 `core:assembly`（`mioDesktopNodeModules`）+ `HeadlessBootstrap` + `MioHttpServer` + 优雅停机 | 碰 Android、放 UI、重复声明内核 Koin 装配 |
| `core:designsystem` | 设计系统：theme（主题/字体/尺寸/形状）+ component（公共组件）+ icon（自绘 ImageVector）+ assets（品牌 logo SVG） | 依赖 app 或业务/数据模块、碰 DB/网络、写业务规则 |
| `core:mediaview` | 聊天、数据详情与创作库共用的媒体呈现层，提供缩略图、全屏图片预览、元数据面板与文件导出，经 `core:domain` 媒体端口读写 | 依赖 app、功能模块或仓库实现 |
| `core:websandbox` | 聊天富内容、插件独立页与 MCP Apps 共用的受控 WebView 沙箱底座（`MioSandbox` 独立 Profile、视口契约、虚拟域与外网策略、主题 CSS 变量、`WebMessageListener` 双向桥协议/分发/挂载与 Compose 容器壳） | 依赖 app/feature 或业务仓库实现、触碰 `MioBrowser` Profile 或清理全局 Cookie |
| `core:a2ui` | A2UI 协议愈合器（自研独立可删位）：A2uiStreamSplitter 流分裂 + A2uiEnvelopeReader 信封读取（哨兵常量住 core:model）；官方出 Kotlin Agent SDK 时整删换 adapter | 依赖 core:model 以外的内部模块、碰 Android、放 UI |

### 2.2 依赖方向（禁止反向 / 循环）

```
app ──→ feature/*               （依赖功能模块：entryProvider 组装其路由 + includes 其 module）
app ──→ core:domain             （用模型 + 仓库接口 + ChatSelection）
app ──→ core:browser            （注册 browser_*，绑定 Activity 生命周期）
  └──→ core:repository          （DI 注入仓库实现：repositoryModule 汇聚 database/datastore/network）
app ──→ core:designsystem       （主题 / 组件 / 图标 / 品牌 logo 资产）
app ──→ core:assembly / core:tools / core:plugin / core:skill / core:knowledge / core:workenv / core:memory / core:mobile / core:backup / core:automation / core:agent / core:kernel / core:runtime / core:flow / core:server-api / core:remote （DI 装配复用 `core:assembly` + `backendRouterModule` 双实现热切换 + Android 平台工具汇合）
server ──→ core:assembly + core:server / core:server-api / core:runtime / core:database / core:browser-core / core:knowledge / core:memory / core:automation / core:backup （纯 JVM 无头服务端薄壳，内核装配单一真相归 `core:assembly`）
core:assembly ──→ 全套纯 JVM core 模块（位于 `core:runtime` 上方，不反向被任何业务 core 或 feature 依赖）
core:server ──→ core:server-api + core:domain + core:model （Ktor Server CIO 薄壳，不依赖执行/仓储实现）
core:remote ──→ core:server-api + core:domain + core:model （OkHttp + SSE 远端实现与 BackendRouter）
feature/* ──→ core:domain       （仓库接口 + ChatSelection + 领域模型）
          ──→ core:model        （领域模型）
          ──→ core:designsystem （主题 / 组件 / 图标）
feature/chat ──→ core:renderengine （vendored markdown 渲染引擎，唯一消费方）
feature/chat ──→ core:contentui    （工具内容准备、版本提交和代码显示插槽）
feature/chat ──→ core:highlight    （聊天代码语法高亮）
feature/browser ──→ core:browser + core:designsystem （固定网页视口的等比浮窗与筛选，app 装配聊天上层插槽）
feature/chat、feature/datadetails、feature/creation ──→ core:mediaview ──→ core:domain + core:designsystem
feature/chat（及后续插件独立页 / MCP Apps）──→ core:websandbox ──→ core:model + core:designsystem
app / feature:chat / feature:workenv ──→ core:editor （公共文本编辑器）
core:editor ──→ core:model + core:highlight + core:designsystem
feature/chat ──→ core:a2ui         （A2UI 愈合器）；执行、投影、交互与流程进度走 core:domain 端口
feature/* ✗──→ app / 其它 feature（禁止反向 / 禁止 feature 间互依赖）
core:repository ──→ core:domain            （纯 JVM：实现全部仓储接口 + repositoryCoreModule）
               ──→ core:database/datastore/network/session （跨平台数据叶子）
core:repository-android ──→ core:repository + core:database + core:datastore + core:network （Android 适配壳：Keystore/SP 镜像/媒体·定位适配/repositoryModule）
core:network ──→ core:model + core:domain  （纯 JVM：实现接口 + 用模型 + 消费 PlatformMediaCodec）
core:session ──→ core:model + core:domain  （实现会话日志：写口/读口；Kotlin JVM 零 Android，见 §12）
core:agent ──→ core:model + core:domain + core:session + core:a2ui （主循环状态机 + 端口；纯 JVM，见 §13）
core:kernel ──→ core:model + core:domain + core:session + core:agent （run 级调度壳：会话串行/跨会话并行/取消/observe；纯 JVM，见 §14）
core:runtime ──→ core:model + core:domain + core:session + core:agent + core:kernel + core:flow （纯 JVM，无 Android 依赖）
core:flow ──→ core:model + core:agent （流程引擎：DAG 链调度，节点协作与历史取段经 FlowCollabRunner/FlowHistorySource 宿主注入）
feature:pets ──→ core:audio + core:pets-core （语音、纯 JVM 桌宠动画包协议与行为引擎；会话和绑定通过 domain 端口）
core:pets-core ──→ core:model （纯 JVM 零 Android/Compose 依赖；Android 与桌面 JVM 宿主共用动画包与状态机）
core:audio ──→ core:model + core:domain （音频设备、语音控制器及播放响度）
core:automation ──→ core:model + core:domain （纯 JVM：触发、派发与记录；任务体经 TaskRunner 接口接入）
core:plugin ──→ core:domain （纯 JVM：NodeJsSandboxEngine + PluginJsRpc + manifest/manager/WS 托管/插件工具；成品 → design/docs/插件宿主API实现.md）
core:plugin-android ──→ core:plugin （Android 适配壳：AndroidJsSandboxEngine + androidx.javascriptengine + 真机 androidTest）
core:tools ──→ core:model + core:domain    （纯 JVM：MCP/本地工具引擎 + HttpWebPageFetcher + WebGrab 公共纯逻辑与 classpath turndown.js）
core:tools-android ──→ core:tools + core:model + core:domain （Android 适配壳：WebGrab/Google WebView 抓页 + WebViewRelease + AndroidMediaCodec + toolAndroidModule）
core:browser-core ──→ core:model + core:domain + core:tools （纯 JVM 浏览器契约、12 工具、共享 JS 与无头 Chromium CDP 引擎）
core:browser ──→ core:browser-core + core:model + core:domain + core:tools + core:tools-android （Android WebView 适配壳与 Activity 宿主）
core:knowledge ──→ core:model + core:domain （KMP `android` + `jvm`：实现知识库两接口；Room 独立桶 knowledge.db 自持，FTS4/CJK 走 SQLiteConnection，ANN 走 AnnEngine 端口）
core:knowledge-android ──→ core:knowledge （Android 适配壳：NDK/CMake USearch JNI + USearchEngine + knowledgeModule）
core:workenv ──→ core:model + core:domain （纯 JVM 跨平台执行环境核心：统一端口 + 文件/搜索/后台作业/工具 + Linux/Windows 宿主机后端，无 Android 依赖）
core:workenv-android ──→ core:workenv + core:model + core:domain （Android 适配壳：jniLibs/proot 装配/ExternalStorageAccess/workenvAndroidModule）
core:memory ──→ core:model + core:domain （实现 MemoryRepository 与 MemoryConsolidationScheduler；自持 Room memory.db；文件按会话、助手、全局分域。注入池供 {{memory_*}}/{{profile_*}} 六个显式宏取值。）
core:mobile ──→ core:model + core:domain （实现 MobileStatusRepository；AccessibilityService 薄壳 + MobileBridge + MobileUiTree 瘦身 XML + MobileCapture 视觉通道〔MediaProjection FGS〕+ MobileAdb ADB 通道〔Shizuku UserService，外部坐标 dev.rikka.shizuku〕+ mobile_* 二十件工具〔组 MOBILE_TOOL_ID，经 mobileTools(…) 汇入 app ToolCatalog；adb_shell 走 ASK 审批〕；服务未启用统一回引导错误，❌ 前缀归工具层；方案 = design/功能/MobileUse/方案.md）
core:skill ──→ core:model + core:domain （实现 SkillRepository + skill/skill_list 工具：全局技能目录 filesDir/skills 文件系统即真相；Agent Skills 开放标准宽容子集 frontmatter；全文回传 = 显式注入零隐式管线；附属文件经 workenv skills/ 第三根读写、脚本经 workenv_shell 执行；方案 → design/功能/工具补全/方案.md D8 增补版 + 成品 = design/docs/技能实现.md）
core:backup ──→ core:model + core:domain + core:database + core:datastore + core:memory + core:knowledge （三库文件级快照/恢复，消费面 = feature:datamanage）
core:renderengine ──→ core:model  （公式适配层复用中立加权缓存；markdown vendored 树仍零内部依赖）
core:contentui ──→ 无内部模块       （Compose、Coroutines、JSON；宿主注入编译器与渲染器）
core:highlight ──→ 无内部模块    （自研轻量引擎：纯 Kotlin JVM · java-library，零依赖）
core:datastore ──→ core:model
core:database ──→ 无            （纯 Room + String，独立，不依赖 core:model）
core:domain ──→ core:model + core:a2ui （api 暴露领域模型 + A2UI 愈合器，经其传递可见）
core:a2ui ──→ core:model       （A2UI 愈合器：自研独立可删位，纯 JVM 零 Android）
core:designsystem ──→ core:model
core:model ──→ 无               （纯 Kotlin · java-library，零依赖）
```

### 2.3 技术栈与使用边界

模块归属和依赖按 §2.1–§2.2 执行。新增能力先找已有入口，同一业务规则由其所属模块实现。依赖版本查构建源，包名、变体和签名查运维规则。[模块清单](../../settings.gradle.kts) · [版本目录](../../gradle/libs.versions.toml) · [构建与签名](ops.md#2-构建与签名)

| 技术 | 负责的工作 | 调用边界 |
|---|---|---|
| Kotlin JVM | 领域模型、契约、状态机与纯计算 | 放入对应纯 JVM 模块。Android 生命周期、存储框架和界面类型留在 Android 适配侧。 |
| Kotlin Coroutines、Flow | 并发执行、取消、状态投影和事件订阅 | 启动者绑定拥有该工作的作用域。页面收集使用生命周期感知入口。阻塞 I/O 和大文本处理由负责该工作的实现分派到合适的线程。 |
| Compose、Material 3、Navigation 3 | 原生 UI、页面状态、导航 | Screen 交 UI 事件给 ViewModel 或已装配的端口。主题、公共控件和页面骨架使用 `core:designsystem`。路由由各 feature 声明，`app` 汇总装配。[UI 开发规范](ui-rules.md) |
| Koin | 实例装配和作用域 | 在现有模块声明依赖和作用域，由 `app` 汇合。构造参数表达实际依赖。组合中的重复行复用已有实例，首屏重依赖按 §3.1 审查。 |
| Room、DataStore、文件与缓存 | 结构化数据、设置、文件资产与派生物 | 先按 §5.5 判定数据归属，调用仓库契约。更新关系数据的事务由写入方拥有，Compose 只消费结果。 |
| OkHttp、kotlinx.serialization | HTTP/SSE、流式协议、JSON 映射 | 网络与协议适配归相应实现层。模型流、工具事件与用户界面快照在各自入口解释，页面重入沿用所属任务和状态源。 |
| `core:renderengine`、jsoup、原生文本布局 | Markdown、公式、富文本解析与展示 | 引擎边界见 §8。聊天渲染层负责解析产物接入、流式半成品和文本交互。缓存键包含输入与造成输出变化的依赖。 |
| Coil、WebView、A2UI | 图片请求与解码、网页能力、协议卡片 | 图片使用现有 Coil 装配。网页能力走已有浏览器或富内容宿主。A2UI 数据处理和 Compose 展示分别沿 `core:a2ui` 与 `feature:chat` 的现有入口。 |

- 通用库和 Gradle 插件的外部版本写入版本目录。Compose 依赖跟随项目的 BOM，显式版本用于当前已有的系统能力或兼容要求，并在其接入点说明原因。依赖变动一并核对 Kotlin、AGP、KSP、BOM 与消费模块的 SDK 范围。Gradle 由 Wrapper 固定。[Gradle Wrapper](../../gradle/wrapper/gradle-wrapper.properties)
- 引入第二种能覆盖同一职责的库时，先说明现有入口的能力缺口、新依赖的拥有模块、向外暴露的契约及怎样验证。属于一个功能的适配留在该功能当前边界，共用时遵守模块方向和 UI 组件两次法则。

---

## 3. 包结构：`app` + `feature`（前端/presentation）

`app`（壳，包名 `com.mine.mio`）只做 DI 装配 + 导航组装 + 应用级资源：

```
app/src/main/
├── AndroidManifest.xml
├── java/com/mine/mio/
│   ├── MioApp.kt / MainActivity.kt
│   ├── di/AppModules.kt          # Koin 装配：appModule（single ChatSelection + BootstrapService + **single AgentKernel（standalone + FileKernelStore + recover，T9.4 装配上移）** + TodoListStore/AgentEventBus/SubagentLiveBus/QuestionBus/SpeechService/PluginManager 六单例 + single<ToolCatalog>（工具装配上移 app：本地工具组 + knowledgeTools(…) + skillTools(…) + mobileTools(…) 汇合）+ SkillRepositoryImpl(filesDir/skills) 单例 + includes(22 个 feature module + toolModule + knowledgeModule + workenvModule + memoryModule + mobileModule + dataBackupModule + automationModule)）
│   ├── navigation/               # AppNavHost（entryProvider 组装各 feature 路由↔Screen + 主页缩放基建（HomeZoomAnchor 锚点下发；进度改由 nav3 每内容子转场提供）+ 转场三 spec 按 Scene.key 分流（chat↔home 走 HomePush/HomePop 零视觉时长载体）+ 出入栈崩溃双守卫；设置家族、助手全家族与全局酒馆三件套三组 entry 拆至同包 SettingsNavEntries/AssistantNavEntries/TavernNavEntries）+ NavTransitions（转场；含主页专项载体）+ HomeZoom（缩放驱动：pageVisibility 在场度 + chatVisibility/homeVisibility 分向时长 + ChatZoomPane/HomeZoomPane 两页缩放容器 + TransitionInputBlocker 转场期输入拦截）——主页真换页 2026-09-22：home 为 nav3 一等路由页，原 HomeOverlayScene 覆盖层已删（同路由双渲染 = release 崩溃「Key HomeRoute was used multiple times」根因）
│   └── infra/BootstrapService.kt # 启动播种（ChatSelection 已上提 core:domain）+ 启动逻辑恢复链（2026-09-21：设置「启动时回到原会话」开 = 校验指针会话存在且归属当前助手后 restoreSession；关/失效 = 懒播种；助手回填走 restoreAssistant 纯内存，任何分支不建空会话；2026-10-15 根治：权威键悬空（指向已删助手）当空走兜底、兜底取首/播种判空一律 assistantsNow 直查——读 Flow 快照会拿 upsert 前旧值 = 兜底静默跳过）
└── res/                          # 应用级资源（values/strings.xml 仅 app_name；drawable/mipmap/theme 启动资源）
```

`feature/<name>`（22 个功能模块〔数量以 `settings.gradle.kts` 为准，防漂移〕，包 `com.mine.mio.feature.<name>`，每模块 = 一个 android-library）：

```
feature/<name>/
├── build.gradle.kts              # namespace com.mine.mio.feature.<name>；依赖 core:model/domain/designsystem（provider 另加 reorderable）
├── src/main/AndroidManifest.xml  # 空壳 <manifest/>
└── src/main/
    ├── java/com/mine/mio/feature/<name>/
    │   ├── …页面 .kt             # Screen/UiState/ViewModel + component/ 私有子组件
    │   ├── navigation/<Name>Route.kt  # 本 feature 的 @Serializable 路由（NavKey）
    │   └── di/<Name>Module.kt         # viewModelOf 装配（appModule includes 汇聚）
    └── res/values/strings.xml    # 本模块文案（R 命名空间隔离，每模块一份）
```

功能模块（以 `settings.gradle.kts` 为准）：`chat`（Agent 主交互面）/ `settings`（设置·个性化）/ `provider`（通用模型）/ `imagegen`（独立高级图片配置）/ `creation`（独立创作库）/ `assistant`（助手）/ `datadetails`（数据详情）/ `tools`（本地工具 + MCP + 知识库绑定）/ `netcapture`（网络抓包调试）/ `logcat`（系统日志抓取调试）/ `preset`（ST 提示词预设）/ `worldbook`（世界书，全局与助手级共用）/ `regex`（正则脚本，全局与助手级共用）/ `userprofile`（用户资料：头像 / 名称 / 用户设定，入口在聊天抽屉底部用户区，与抽屉经 UserProfileSharedKeys 共享元素转场）/ `knowledge`（知识库：RAG 形态 A 管理两页——列表 + 详情文件/配置两 TAB，入口在设置功能配置 MCP 下方）/ `home`（主页：聊天页双击输入栏居中胶囊进入；2026-09-22 用户拍板**真换页**——home 是 nav3 一等路由页（SinglePane），缩放/淡入由 app 壳 HomeZoomPane 按本页「在场度」（nav3 每内容子转场）演：自胶囊锚点 0.72 长出 + 快速淡入、离场镜像回放（2026-09-21 拍板拆共享元素飞行改整页缩放，视觉保留）；底部导航栏三槽位（房子/+/设置），点 + 出栈回聊天页）/ `workenv`（工作环境管理三页，见 §9）/ `memory`（记忆管理三页）/ `skill`（技能管理三页：列表 + 详情文件资产 + 文件编辑；入口在设置功能配置知识库下方、记忆上方，成品 = design/docs/技能实现.md）/ `datamanage`（数据管理单页：三库备份导入和导出）/ `globalconfig`（全局配置：三层配置 GLOBAL 层种子页——新建助手的出厂默认参数，入口在设置·通用设置·偏好设置下方；方案 → `design/功能/全局配置/方案.md`）/ `voice`（语音服务：云端 TTS / ASR 接入配置页；本地 ASR 模型接入后仍在本页选服务来源，不另开页；入口在设置·功能配置；方案 → `design/功能/语音服务/方案.md`）/ `flow`（流程管理两页：列表 + 画布编辑器〔FlowCanvas 节点/边编辑与 FlowActionSheet〕；流程 = FlowGraph DAG，执行走 feature:chat FlowTurnService）/ `automation`（自动化管理单页：时间/事件触发任务与运行记录，触发引擎在 core:automation，入口在设置·功能配置）。

依赖方向 `feature/* → core:domain + core:model + core:designsystem`，**禁止 feature → app、禁止 feature 间互依赖**。

### 3.1 运行时与聊天入口

`AgentRuntimeFactory` 创建进程级 `AgentKernel`，装配 `TurnPipelines`（经 `TurnModeRegistry` 解析 `FREE`/`FLOW` 或扩展执行模式）、`TurnPipelineRegistry`（按 `HookScope` 四级作用域 `Global`/`Assistant`/`Session`/`Run` 动态托管轮次级 `TurnLifecycleHook`、流程级 `FlowLifecycleHook`、步/工具级 `AgentHook` 与会话/压缩级 `SessionLifecycleHook`，并在运行收尾与删会话时自动回收）、`ReplyCommitter`、FLOW、子代理和运行日志。生产 Koin 定义位于 `app/di/AgentRuntimeModule.kt` 与 `server/.../HeadlessRuntimeModule.kt`。冷启动先恢复账本，再对账交叉会话投递、启动后台回投和时间扫描。AppFunctions、debug、主聊天和子页共用该运行时。冷启动按主库运行终态对账，将尚未提交终态的在途运行记为中断。

聊天宿主持有当前选择、草稿、驻留时间线和渲染投影。受信任的 UI 适配器调用 `SessionSendCommands`、`AgentCommands`、`AgentPresentation` 和 `AgentInteractions`。非 UI 调用方使用 `AgentCommands.submitExternal` 和 `AgentQueries`；额外交互能力仅由可信宿主授予。恢复、发送占用、配置有效性、消息持久化、后台回报和业务清理由逻辑层拥有。Gradle `agentBoundaryGate` 检查 runtime 编译依赖闭包和所有功能模块的执行类禁入。

#### 3.1.1 任务、页面与呈现的生命周期

| 事实 | 所有者 | 页面退出和回来时的处理 |
|---|---|---|
| 任务归属、生成内容、工具结果与完成状态 | 进程级 Agent 运行时 | 页面重新订阅当前执行状态。任务完成或取消由原执行链处理。 |
| 当前会话的消息与在飞内容 | 聊天投影 | 综合已有消息和在飞状态生成最新快照。旧订阅收到的结果按原会话和回复身份归位。 |
| 展开、阅读位置和工具面板的本地交互 | 页面和所属组件 | 按现有路由、保存状态和读位契约恢复。保存的 UI 状态只描述交互。 |
| 本帧布局、绘制、动画和显示用缓存 | 渲染组件 | 由内容与环境派生。缓存可以重建，入场资格按内容来源决定。 |

- 聊天 `StateFlow` 是当前快照。订阅恢复时允许直接收到最新值和跨越中间快照。需要保留顺序的执行事件由执行链路处理，展示层从当前快照重建画面。[Lifecycle-aware flow collection](https://developer.android.com/topic/libraries/architecture/coroutines)
- 判断内容是否来自前台实时追加时，从现有会话、回复和内容块身份及观察边界取证。组件重新挂载、读到第一份快照、缓存命中和任务仍在运行分别描述不同事实。渲染准入与恢复表由 UI 规范统一定义。[流式内容来源与恢复](ui-rules.md#391-流式内容来源与恢复)

---

## 4. 包结构：`core:domain`（业务，包名 `com.mine.mio.core.domain`）

> `core:domain` 采用 **java-library** 类型（Kotlin JVM + java-library 插件），纯业务逻辑，**不碰 Context / Room / 网络 / UI**；宏引擎已以**纯 Kotlin** 落地（`prompt/macro`，无 QuickJS——ST 宏语义可直接复刻，无需嵌 JS 引擎）。领域模型已上提 `core:model`。当前含仓库接口 + 助手生命周期用例 `assistant/`（AssistantCardImport 导卡级联 / AssistantDeletion 删助手级联，自 feature:assistant VM 下沉的可测用例）+ 工具循环预算 `toolloop/`（ToolLoopBudget 估算 / ToolLoopCompactor 轮间清旧压缩，自 feature:chat 下沉）+ 开场白播种域规则 `greeting/`（GreetingSeeder 候选裁决/逐条独立宏解析/守卫落库 + GreetingPreview 预览态值对象，自 feature:chat ChatGreetingSeeder 下沉；竞态编排与 UI 投影留 feature 侧）+ 提示词组装 `prompt/`（预设与宏、世界书、正则、角色卡、项目与记忆等按运行时配置参与组装；ST 兼容范围见 §1）+ 任务代理底座 `task/agent/`（TaskAgentRunner 唯一运行时 + TaskAgentSpec 声明〔含 toolContext = 工具执行协程上下文，runner 只透传不解读；方案 → design/功能/任务代理/〕，2026-10-21 落地）+ 工具面 `tool/` 里的 **AgentSessionContext**（派发上下文协程元素 `(sessionId, replyId)`：谁发起带工具的回环谁携带，agent_run 的父归属与出生锚从这里读、**不读全局选中**——2026-10-22 归属修正根治切会话串台/孙代冒充兄弟两案，取证与设计 → design/功能/工具异步/方案.md 修订块）。

```
core/domain/src/main/java/com/mine/mio/core/domain/
├── repository/      # 仓库「接口」（只定义不实现）：39 个（数量以本目录为准，防漂移。实现分布：聊天系与四件套 CRUD、附件、MCP、工具配置、流程/自动化配置、用量·存储统计在 core/repository；知识库 4 个：KnowledgeBase/KnowledgeIndex 在 core/knowledge、Embedding/Rerank 在 core/network；网络面：ChatStream/RemoteModel/ImageGeneration/NetworkLog/Asr/Tts 在 core/network；工作环境 3 个：WorkEnv/WorkEnvFile/LinuxEnv 在 core/workenv；记忆：MemoryRepository 在 core/memory〔memory.db 独立桶，scope 复合键三域〕+ consolidation 调度接口随记忆域；DataBackup 在 core/backup。下列树为代表性条目，全量以目录为准）
│   ├── SelectionStore.kt         #   当前选中：modelId/assistantId/sessionId Flow + setModelId/setAssistantId/setSessionId（会话指针持久，供启动恢复「回到退出前会话」，受设置 restoreLastSession 门控，2026-09-21）
│   ├── SettingsRepository.kt     #   个性化设置：themeSettings/userProfile 等 Flow + themeSettingsSnapshot() / userProfileSnapshot()（两口均首帧同步快照，读 SP 镜像非 suspend；档案口 2026-10-09，供头像共享元素两端预填）+ 四个 set（含自定义主题列表）+ 偏好开关 set（含 setRestoreLastSession 启动逻辑，默认开）
│   ├── ProviderRepository.kt     #   提供商：providers Flow + getById + upsert/delete/reorder（按名查找 getByName 已铲除，身份定位一律 id）
│   ├── ModelRepository.kt        #   模型：models Flow + getByProvider(providerId)/upsert/delete（upsert：id 空 = 新挂载，按 (providerId, wireId) 查重铸 UUID 主键）
│   ├── AssistantRepository.kt    #   助手：assistants Flow + upsert/delete
│   ├── SessionRepository.kt      #   会话：observeByAssistant/upsert/delete/touch
│   ├── MessageRepository.kt      #   消息树（ChatGPT 式分叉树，非 ST 语义——树不在四件套借鉴范围内）：getBySession/appendUser/appendAssistant/regenerate/versionsOf/selectVersion/delete
│   ├── ChatStreamRepository.kt   #   流式补全：stream(request) → Flow<ChatStreamEvent>
│   ├── RemoteModelRepository.kt  #   远端模型目录：listModels(provider) → List<ModelInfo>（「自动获取模型」）
│   ├── KnowledgeBaseRepository.kt #  知识库 CRUD（RAG 形态 A，多库并存 + 助手软引用换绑）
│   ├── KnowledgeIndexRepository.kt # 知识库索引：导入/重试/重建/陈旧统计 + search（返回命中+诊断统计，查询向量化失败抛可读异常由工具层接住）
│   ├── EmbeddingRepository.kt    #   文本嵌入：embed(provider,model,texts,dimensions?) → List<FloatArray>（OpenAI 兼容 /embeddings）
│   ├── RerankRepository.kt       #   精排：rerank(provider,model,query,documents,topN) → List<RerankHit>（/rerank，可选增强失败降级）
│   ├── WorkEnvRepository.kt      #   工作环境 CRUD（M1：workEnvs Flow + getById/create/rename/delete；存储 = filesDir 目录树即真相，实现在 core/workenv）
│   ├── WorkEnvFileRepository.kt  #   工作环境文件面（用户侧）：listDir/readText/importFile/delete/exportZip/stats/capabilities；契约 null/false 绝不抛
│   ├── AttachmentRepository.kt  #   附件：真相目录 filesDir/upload/ 扫描 + 孤儿清扫 + 引用判定
│   ├── SessionForkRepository.kt #   真 fork 两形态：branchSession 全量分支 / forkWindow 窗口拷贝
│   ├── ConfigRepository.kt      #   全局配置三层（GLOBAL 层种子键值）
│   ├── ToolSettingsRepository.kt #   工具级配置（tool_settings）
│   ├── UsageStatsRepository.kt  #   用量统计（token 六列聚合读面）
│   ├── StorageStatsRepository.kt #   存储统计（各桶体积）
│   └── LinuxEnvRepository.kt     #   工作环境 Linux 面（M2）：status 状态机流 + install/reinstall/uninstall（null=成功，非 null=可读错误文本）+ imageInfo；实现在 core/workenv linuxenv/（T14 落地）
├── ChatSelection.kt # 「当前选中」态（模型/助手/会话指针三者均落 DataStore 持久：selectSession 落 id、clearSession 落空串；selectAssistant = **存旧取新**（2026-09-22）：按助手内存寄存表 lastSessionByAssistant 恢复该助手上次会话，无记录仍落懒播种，恢复值经 SessionRepository 校验存在+归属、失效走「先上屏后纠偏」精确撤销；表不落盘 ⇒ 重启只恢复退出前那个助手（冷启动语义不变）；会话选中三写点收敛私有 setSession（表只在此更新）；启动恢复专用 restoreAssistant/restoreSession 纯内存回灌——不清空不回写避免竞态互抹，仅 BootstrapService 调用；**restoreAssistant 让位三态判据（2026-10-15 根治首启空助手卡死）：空指针必灌（旧 selectionTouched 一刀切连首启兜底也挡）/ 预填猜测 primedAssistantId 可被权威值纠偏 / 用户确定意图不覆盖**；依赖 SelectionStore + SessionRepository 接口 + 协程，纯 JVM）
├── SelectionWriter.kt # 选中落盘写者（internal，2026-10-15 自 ChatSelection 拆出：原文件撞单 .kt 300 硬门；行为零变化的纯搬家 + 判据根治）——Channel 单消费者串行落盘（入队序 = 落盘序）、同值去重基准 persisted*（最近写盘成功值）、切助手候选会话归属校验在消费者内做（失效回调主类撤表+精确撤销）；与 ChatSelection 的边界 = 选中态（内存真值）vs 落盘
└── prompt/          # 提示词组装（核心业务，ST 兼容语义；原名 tavern/，2026-09 更名）
    ├── card/        #   角色卡 V2 解析（CharacterCard / JsonParser / AssetMapper）
    ├── macro/       #   宏引擎（TavernMacroResolver 门面 → engine/ 新引擎 = ST Macros 2.0 纯 Kotlin 移植，2026-09-15 阶段 6 换芯·三大门全绿；MacroEvaluator/Strftime 旧引擎 = 死代码候命态原样保留，删除待用户明令）
    ├── regex/       #   正则脚本（RegexEngine + ST 导入导出映射）
    ├── worldbook/   #   世界书（激活扫描 matchKeys=ST 语义：斜杠正则覆盖一切 / 平文本字面量×大小写敏感×完整单词 / 收集 / 四路合并 / 布局 / 深度分组 + ST lorebook 映射）
    ├── preset/      #   预设（展开 / 默认工厂 / ST 导出映射）
    ├── memory/      #   记忆注入池（MemoryPools 三级×两栏 6 池 + MemoryPoolBuilder；{{memory_*}}/{{profile_*}} 六宏取值源，由 ChatPromptAssembler 装配，Mio 原生扩展不碰四件套语义）
    └── pipeline/    #   编排器（PromptBuilder.build → PipelineResult，产提供商无关的 List<PromptMessage>；wire JSON 在 core:network）
```

---

## 5. 包结构：数据叶子 + 实现（`core:database` / `core:datastore` / `core:network` / `core:repository`）

> 原单模块 `data` 拆成 4 个叶子模块：`database`（Room）、`datastore`（DataStore）、`network`（网络）、`repository`（实现汇聚，依赖前三个 + domain + model）。旧 `mcp` / `rag` / `image` 目录未落地（远期预留，届时再建模块）。

### 5.1 `core:database`（持久化，包名 `com.mine.mio.core.database`）

```
core/database/src/main/java/com/mine/mio/core/database/
├── db/MioDatabase.kt  # Room 主库（Beta 1 基线 `version = 1`，`exportSchema = true` 导出基线 JSON 至 `core/database/schemas/`；已移除破坏性清库兜底，后续变更一律写正式 `Migration`）
├── entity/                 #   18 实体：Assistant/Provider/Model/Session/Message(★树节点)/MessagePart 六基础表 + McpServer + Preset/PresetEntry + WorldBook/WorldBookEntry + RegexScript/RegexGroup + AssistantWorldBook/AssistantRegexScript 交叉表 + Flow/Automation/ConfigSnapshot 三配置表；AssistantEntity 含 knowledge_base_id 知识库软引用列（''=未绑定，删库不回清）与上下文压缩四列（compress_model_id 软引用 / compress_trigger_percent 默认 0=关闭自动 / compress_keep_percent 默认 30 / compress_target_tokens 默认 1000）；MessagePartEntity 含 folded_from_id/folded_to_id 两可空列（仅 type='summary' 摘要分片用）；MessageEntity 含 token 六列——`prompt/completion/cached_tokens` = 本次生成累计（2026-10-17 语义）+ `last_prompt/completion/cached_tokens` = 最后一轮请求真实值（2026-10-22 上下文环）；WorldBookEntryEntity 含 case_sensitive/match_whole_words ST matchKeys 条目匹配选项两列；ModelEntity 含 context_tokens 模型级上下文窗口列（`0` = 未手填 ⇒ 消费侧按 `DEFAULT_CONTEXT_TOKENS` = 262000 生效；★ 消费方 = 自动压缩分母 + 工具循环预算）；⚠ 全项目**五列**声明了 `@ColumnInfo(defaultValue)`（`model.wire_id` / `model.context_tokens` / `assistant.compress_trigger_percent` / `assistant.compress_keep_percent` / `provider.provider_kind`）⇒ 只有这五列的 DEFAULT 由 Room schema 校验硬比，其余各列默认值不参与校验）；ProviderEntity 含 `provider_kind` 列（MODEL / VOICE，默认 MODEL，**语音渠道与通用提供商显式分家**）
├── dao/                    #   15 DAO（MessageDao 管树·版本；AssistantRefDao 管助手交叉引用）
└── di/                     #   DatabaseModule.kt（databaseModule：Room 实例 + 15 DAO 单例；清库兜底口径见本节末）
```

**★ Beta 1 基线与迁移口径**（本条为唯一权威详版；根 `AGENTS.md` / `CLAUDE.md` §0 第 1 条只留结论）：

- **Beta 1（`0.0.1-beta.1`）为正式第一版基线**：全 6 个 Room 数据库（`mio.db` / `usage.db` / `video.db` / `flow-execution.db` / `knowledge.db` / `memory.db`）全部归零重置为 `version = 1` 并开启 `exportSchema = true`，导出首份基线 `1.json` 归档于对应模块 `schemas/` 目录。
- **不兼容早期 Alpha/预览版数据**：此前所有预览期旧列、旧回填、旧迁移代码已彻底清空；用户清空旧预览数据后从 Beta 1 干净起步。
- **Beta 2 起严格执行正式迁移**：全部数据库已移除 `fallbackToDestructiveMigration`，今后任何 schema 变更必须递增版本号、编写并单测对应 `Migration(old, new)`，确保 Beta 2+ 平滑兼容 Beta 1 用户数据。

### 5.2 `core:datastore`（DataStore 设置，包名 `com.mine.mio.core.datastore`）

```
core/datastore/src/main/java/com/mine/mio/core/datastore/
├── SettingsDataStore.kt          # 个性化设置底层读写（颜色模式/主题/动态颜色/自定义主题 JSON 4 键；themeSettings 每次发射顺写主题 SP 镜像 + themeSettingsSnapshot 首帧同步快照；userProfile 同款顺写档案镜像 + userProfileSnapshot）
├── PreferenceSettingsDataStore.kt # 偏好开关底层读写（restoreLastSession 等开关键）
├── SelectionDataStore.kt         # 选中态底层读写（当前模型/助手/会话指针 3 键，重启恢复）
├── ToolDescriptionDataStore.kt   # 工具描述覆盖底层读写（tool_descriptions）
├── ToolSettingsDataStore.kt      # 工具级配置底层读写（tool_settings）
├── ThemeMirror.kt                # 主题四键 SP 镜像（internal；首帧同步读出做 MainActivity initialValue，根治启动主题闪变；DataStore 仍为唯一权威源，镜像失效最坏 = 闪一帧等同旧行为）
├── ProfileMirror.kt              # 用户档案三键 SP 镜像（internal；首帧同步读出做共享元素两端与聊天页用户头的 initialValue，根治头像转场首帧飞兜底字母）
├── PreferenceMirror.kt           # 偏好开关 SP 镜像（internal；首帧同步快照，防重进首页以默认值起播）
├── EffectMirror.kt               # 特效五键 SP 镜像（internal；ChatScreen 重进首帧同步快照）
├── StartupMirror.kt              # 启动指针四键 SP 镜像（internal；ChatSelection 构造期同步读做首帧预填，BootstrapService 冷启动以权威值整体回填）
└── di/DataStoreModule.kt         # dataStoreModule：五个 DataStore 实例单例（Settings/PreferenceSettings/Selection/ToolDescription/ToolSettings；语音配置已迁主库，无 voice DataStore）
```

### 5.3 `core:network`（网络，包名 `com.mine.mio.core.network`）

```
core/network/src/main/java/com/mine/mio/core/network/
├── util/                   #   JSON 助手（JsonOrNull null-safe 取值 + MergeJson 合并）
├── transport/              #   端点与鉴权原语（Endpoint / Auth / HttpFailure 可读失败态）
├── http/HttpClients.kt     #   OkHttp 客户端装配
├── stream/SseFrameDecoder.kt  # SSE 帧解码器
├── request/                #   请求体构建（JsonBody + MultipartForm）
├── chat/                   #   流式客户端：ChatStreamRepositoryImpl + 四种 StreamFormat（OpenAi / OpenAiResponses / Claude / Gemini，请求构建 + 解析归一）+ DeltaContentParsers/ImageEncoder/Claude 附件块
├── model/                  #   远端模型目录（RemoteModelRepositoryImpl /models 解析 + ModelListCache）
├── embedding/              #   RAG 客户端：EmbeddingRepositoryImpl（/embeddings 批量嵌入）+ RerankRepositoryImpl（/rerank 精排），仅 OpenAI 兼容格式
├── imagegen/ImageGenerationRepositoryImpl.kt  # 图像生成客户端
├── voice/                  #   语音客户端：AsrRepositoryImpl（识别）+ TtsRepositoryImpl（合成）+ AsrRequestShape
├── debug/                  #   抓包采集：NetworkDebugInterceptor + ResponseCapture 响应体三通管 + NetworkLogStore（NetworkLogRepository 实现）
└── di/NetworkModule.kt     #   networkModule：ChatStream/RemoteModel/Embedding/Rerank/ImageGeneration/Asr/Tts/NetworkLog 仓库绑定
```

### 5.4 `core:repository`（实现，包名 `com.mine.mio.core.repository`；下列树为代表性条目，全量文件以目录为准）

```
core/repository/src/main/java/com/mine/mio/core/repository/
├── Mappers.kt                   # 实体↔领域模型映射（Provider/Assistant/Session/Message；Model 段在 MappersModel.kt）
├── MappersModel.kt              # Model↔ModelEntity 映射（含 wireId 回退防御与 contextTokens 直通）
├── SelectionStoreImpl.kt        # 选中态实现（委托 SelectionDataStore）
├── SettingsRepositoryImpl.kt    # 个性化设置实现（委托 SettingsDataStore；themeSettingsSnapshot / userProfileSnapshot 直透镜像快照）
├── ProviderRepositoryImpl.kt    # 提供商 Room 实现（api_key 经 ApiKeyCipher 编解码，落盘密文；**providers 流只出 kind=MODEL，upsert 保留库内 kind/sort_order**）
├── ModelRepositoryImpl.kt       # 模型 Room 实现（UUID 主键铸造 + (providerId, wireId) 查重；providerName 仅 join 填充展示；capability_config 编辑保留；**kind 守卫：模型类型必须被提供商种类允许**）
├── VoiceProfilesRepositoryImpl.kt # 语音配置实现（存储 = provider + model：**只在 kind=VOICE 里按连接复用/新建**、参数写 model.capability_config、删配置只回收 VOICE 无主 provider；密钥只在 provider.api_key）
├── security/ApiKeyCipher.kt     # api_key 编解码（接口 + Android Keystore AES-256-GCM；enc:v1 密文、旧明文兼容读）
├── AssistantRepositoryImpl.kt   # 助手 Room 实现
├── SessionRepositoryImpl.kt     # 会话 Room 实现
├── MessageRepositoryImpl.kt     # 消息树 Room 实现（ChatGPT 式分叉树：孩子挂「当前选中版本行」id、切版本=切整棵下游子树、is_selected 即落库分支指针；扁平行→选中路径时间线 + 事务保证 is_selected 唯一；分片互转见 MessagePartMapping.kt、摘要增删事务见 MessageSummaryOps.kt）
├── MessagePartMapping.kt        # `message_part` 行 ↔ ChatMessagePart 的唯一互转点（读侧 toPart 的 else 收容未知 type 并只记一行 W；写侧 toPartEntity / persistParts / groupPartsByMessage / joinedText；护栏 = MessagePartTypeCoverageTest）
├── MessageSummaryOps.kt         # 摘要行增删事务体（insert 三道门卫：挂折叠点之下并把下游整批改挂到自己名下；unfold 先把下游改挂回折叠点再删空摘要行）
└── di/RepositoryModule.kt       # repositoryModule：绑定 domain 接口→实现 + includes(database/dataStore/network)
```

### 5.5 存储五档判据树（唯一权威详版；2026-10-10 用户拍板）

> 新增任何落盘物之前先过这棵树。「数据是**真相**还是**派生可再生**」是第一判据——派生物丢得起
> （丢了退回现算/重建路径），真相丢不起（丢 = 用户数据归零）。根 `CLAUDE.md` 不留细节，全在此。

```
这份数据丢了，用户能无感或自愈吗？
├─ 不能（丢了就是丢用户数据）⇒ 【真相】
│   ├─ 结构化/要事务/要关系查询        → 主库 Room（core:database，schema 变更走 §5.1 清库口径）
│   └─ 键值/设置/指针                  → DataStore（core:datastore，唯一权威源）
│       （真相的义务：必须参与备份/导出/迁移考虑；存储介质由 app 层统一决定）
└─ 能（可由真相重新算出/重建）⇒ 【派生】
    ├─ 首帧同步要用（慢路径会闪）        → SP 镜像（core:datastore Mirror 族：DataStore 仍是权威源，
    │                                     镜像失效最坏 = 一帧旧值，同款语义自愈）
    ├─ 重建成本高、体积大、按设备级     → 独立桶（knowledge.db：嵌入向量，删桶重建）
    └─ 重建成本低、纯加速               → cacheDir（**系统随时可清** = 免运维的失效路径；
                                          只许 feature 自持自扫，文件帽封顶，坏文件当空）
        （派生的义务：任何一处消费必须先有「缓存未命中」的完整现算路径——缓存只是加速器不是依赖）
```

落地例（首例 = 2026-10-10 显示换肤快照，design/功能/显示换肤快照/方案.md）：

- **主库不存派生物**（方案 B 铁律）：消息原文是真相；换肤产物是 f(原文, 脚本表, 宏五值) 的
  纯函数 ⇒ 派生。快照落 `cacheDir/display_cache/<sid>.skin.json`（每会话一文件 + 三重帽 +
  坏文件当空），慢脚本名单落 feature/chat 自持 SP `display_regex_state`——两者都不进备份、
  不进导出、不清库路径，cacheDir 被系统清 = 快照层整体退回现算路径，行为无损只慢一次。
- **判据树的硬推论**：派生物**永不回写真相**（换肤产物不回填 message 表）；派生物的键必须
  含全部失效指纹（脚本指纹/宏指纹/原文指纹——缺一 = 静默旧皮，见 DisplaySkinFingerprints）。

---

## 6. 包结构：横向共享（`core:model` / `core:designsystem`）

> `core` 拆 **24 个子模块**（数量以 `settings.gradle.kts` 为准，防漂移）：`model`（领域模型）、`domain`（业务 + 接口，见 §4）、`session`（会话事件日志，M0，见 §12）、`agent`（Agent 主循环，M1，见 §13）、`kernel`（运行调度壳，P1，见 §14）、`flow`（流程引擎）、`audio`（录音能力）、`automation`（自动化引擎）、`database` / `datastore` / `network`（数据叶子，见 §5）、`tools`（工具引擎：MCP + 本地工具）、`plugin`（插件引擎：Jetpack JavaScriptEngine 跨进程 V8 沙箱，成品 = design/docs/插件宿主API实现.md）、`knowledge`（知识库引擎，见 §7）、`workenv`（AI 工作环境引擎，见 §9）、`memory`（记忆引擎）、`skill`（技能引擎：全局文件资产 + skill/skill_list 工具，成品 = design/docs/技能实现.md）、`mobile`（手机自动化操控引擎：无障碍/视觉/ADB 三通道 mobile_* 二十件，方案 → design/功能/MobileUse/方案.md）、`backup`（数据备份引擎，消费面 = feature:datamanage）、`renderengine`（渲染引擎，见 §8）、`highlight`（代码语法高亮，自研轻量引擎，历史溯源见其 NOTICE.md）、`a2ui`（A2UI 愈合器，自研独立可删位，见 §2.1）、`repository`（实现汇聚，见 §5.4）、`designsystem`（设计系统）。

### 6.1 `core:model` — 领域模型（纯 Kotlin · java-library，零 Android 依赖）

```
core/model/src/main/java/com/mine/mio/core/model/   # ★ 领域模型
├── ChatMessage.kt      # 聊天消息（ChatRole + List<ChatMessagePart> + 树字段 parent/swipe/version + usage「本次生成累计」/ lastUsage「最后一轮真实值」/ stats）
├── ChatMessagePart.kt  # 消息内容块 sealed（Thinking/Text/Tool/Image/Document/Summary；思考块仅来自上游原生思考字段；Summary = 上下文压缩摘要分片，渲染折叠缝标记）
├── ChatStream.kt       # PromptMessage / ChatStreamRequest / ChatStreamEvent sealed
├── ChatSession.kt      # 会话（id/标题 + assistantId/modelId/时间戳）
├── TokenUsage.kt       # 补全 token 用量归一
├── ModelInfo.kt        # 模型信息（id=UUID 主键 / wireId=请求用模型名 / providerId=身份 FK / providerName=仅展示；+ ModelType/Modality 枚举 + contextTokens 模型级上下文窗口（0=未手填 ⇒ 默认 262000；消费方 = 压缩分母 / 工具预算）+ DEFAULT_CONTEXT_TOKENS 常量）
├── Provider.kt         # 提供商（+ ProviderType 枚举 + **ProviderKind 枚举 MODEL/VOICE**：种类决定归属页面与可挂模型类型，`allows/modelTypes` 为单一判据）
├── Assistant.kt        # 助手人设
├── ThemeSettings.kt    # 主题设置模型
├── CustomTheme.kt      # 自定义主题（@Serializable）
├── ColorMode.kt        # 颜色模式枚举
├── log/MineLog.kt      # 进程级日志汇点（预期内失败唯一落点；缺省空实现 ⇒ JVM 单测零副作用，Android 侧由 app 壳装到 android.util.Log）
└── cache/SynchronizedLruCache.kt  # 有界 LRU 原语（accessOrder 逐出 + 单锁互斥；core/feature 两侧共用的唯一实现）
```

> `core:model` 唯一依赖 `kotlinx-serialization-json`，可 JVM 单元测试。另含两个**零依赖基础设施**子包（`log/` 日志汇点、`cache/` 有界 LRU 原语）：它是全层可见的零依赖叶子，core 与 feature 两侧共用，不为工具类单开模块。

### 6.2 `core:designsystem` — 设计系统（Android library · namespace `com.mine.mio.core.designsystem` · 依赖 `core:model`）

```
core/designsystem/src/main/
├── assets/icons/                      # 品牌 logo SVG（provider/model 两子目录，存量以目录为准；解析只扫这两子目录，见 ops.md §1.4）
├── java/com/mine/mio/core/designsystem/
│   ├── theme/                         # 颜色/字体/尺寸/形状/主题（PresetTheme · CustomThemeScheme · Type · Shape · Dimens · ExtendColors · Theme + color/ HCT + preset/ 2 套预设（品牌蓝 + Claude；光谱/马卡龙/莫兰迪/千禧风已删 2026-09-19））
│   ├── component/                     # 公共组件（Vibration · CardGroup · EntityIcon（全局唯一图标派发器：图片/品牌 SVG/首字 + 背景/尺寸/形状 style）· ModelMetaLabel · Tag · EntityCard（全项目列表气泡唯一标准：subtitle/badge/trailing 槽位，禁止私有列表卡变体） · SwipeDeleteCard · SegmentedChoiceRow/SegmentedMultiChoiceRow（M3 分段单/多选，无打勾仅高亮）· SegmentTabRow（页内胶囊页签）· SectionLabel（列表分区主色小标题，预设条目+世界书详情共用）+ 页面骨架 SettingsPage（整页单滚动）/SettingsTabsPage（固定页签+页签内滚，IME inset 骨架统一消费）· SettingsLayout/SettingsCollapsingTopBar/rememberSettingsTopAppBarState + 编辑器 CursorFollowTextField/EditorFields 家族）
│   └── icon/                          # 自绘图标（AppIcons 统一入口 + imagevector/ 原料库）
└── res/values/strings.xml             # 组件字符串（预设主题名×2 / 预设字体名×3 / 模型元数据×8 / 滑动操作×2 / 模型选择×2 / 通用 more / settings_back）
```

> 原 `app/ui/{theme,component,icon}` 与 `app/assets/icons` 已**整体上提至此**（P1 迁移）；`app` 不再持有共享 UI 主题/组件/图标与品牌 logo 资产。

---

## 7. `core:knowledge`（知识库引擎 · RAG 形态 A）

> 独立模块 + **独立桶 knowledge.db**（四表 knowledge_base / knowledge_document / knowledge_document_source / knowledge_chunk，FK CASCADE 库→文档→原文分段与索引块；Beta 1 起重置 `version = 1` + `exportSchema = true` 并移除 `fallbackToDestructiveMigration`，见 §5.1 末）。显式工具 `search_knowledge` 与回答前检索动作共用索引仓库。预检索的提示词摆位由生效预设提供，边界见 `core/knowledge/CLAUDE.md`。权威方案档案：`design/功能/RAG检索/方案.md`（v3.1，一期已实施 2026-09-17；二期形态 B 聊天历史 RAG 表结构已预留，纯增量）。局部铁律另见 `core/knowledge/CLAUDE.md`，文件操作与原文生命周期见 `design/docs/知识库配置实现.md`。

```
core/knowledge/src/main/java/com/mine/mio/core/knowledge/
├── entity/                 #   KnowledgeBaseEntity / KnowledgeDocumentEntity / KnowledgeDocumentSourcePartEntity / KnowledgeChunkEntity
├── dao/                    #   KnowledgeBaseDao / KnowledgeDocumentDao / ChunkDao（含 getPendingByDoc 重试补嵌入 / countStale 陈旧检测）
├── db/KnowledgeDatabase.kt # knowledge.db（Beta 1 基线 v1 · exportSchema = true · 正式 Room Migration · chunk 含 kb_id 冗余列 + embedding BLOB + model/dim 陈旧检测 + 形态 B 预留列）
├── chunk/                  #   Chunker（段落边界优先 + 滑窗 800/160）+ DocParser（txt/md UTF-8 抽取）
├── search/                 #   Cosine（暴力余弦，Dispatchers.Default）+ EmbeddingCodec（FloatArray↔BLOB 编解码）
├── tool/KnowledgeTool.kt   # search_knowledge 工具 + knowledgeTools() 装配函数（ChatSelection 运行时解析绑定库；全失败态返回可读错误文本，绝不抛异常）
├── KnowledgeMappers.kt     # 实体↔领域模型映射
├── KnowledgeBaseRepositoryImpl.kt / KnowledgeIndexRepositoryImpl.kt  # 实现 domain 两接口（入库/检索管线：分批 embed ≤64/批、失败重试、阈值 + 粗排 topK×4 + 可选 /rerank 精排降级）
└── di/KnowledgeModule.kt   # knowledgeModule：Room 实例 + DAO + 两仓库绑定（app 装配 includes）
```

> JVM 单测在 `src/test/`：ChunkerTest（6 例：段落边界/滑窗重叠/CRLF 归一/空白块）+ SearchMathTest（6 例：余弦/topK/编解码往返）。

---

## 8. `core:renderengine`（渲染引擎 · vendored 源码模块）

> 富文本渲染引擎（2026-09-19 新建，脱离旧 markdown 依赖的落地载体；Android library · markdown 侧 vendored 零依赖纯 Kotlin，公式侧 api 传递 `latex-renderer` + Compose 基础设施，无内部模块依赖）。**模块铁律：原包名 = 外来源码（可对上游 rebase），`com.mine.mio.core.renderengine` 包名 = 自研适配层**——一眼分清哪块代码从上游同步、哪块自己维护。内容消费方 = `core:contentui`（普通 Markdown AST → 原生 Compose，原生 HTML 按上下文适配），`feature:chat` 仍持有列表级公式测量入口。权威溯源档案：`core/renderengine/NOTICE.md`；局部铁律另见 `core/renderengine/CLAUDE.md`。

**① markdown 引擎**：内置 JetBrains/markdown 的固定发布源码，保留 `org.intellij.markdown.*` 包名；固定版本、源包校验、范围、必要适配与回归入口唯一登记于 `core/renderengine/NOTICE.md`。普通 Markdown 由 `core:contentui` 直接消费 AST，原生 HTML 才走上下文适配；公式预抽取只有一个入口。同步上游时先审计覆盖和失活补丁，只适配仍需保留的能力，不机械重放旧补丁；CommonDefs 按所选版本的 common/JVM 两份源文件核对合并。

**② 公式引擎（已落地，2026-09-19）**：[huarangmeng/latex](https://github.com/huarangmeng/latex)（MIT），**直接依赖不 vendor**——Maven Central `io.github.huarangmeng:latex-renderer:1.5.5` 单坐标（`latex-parser`/`latex-base` 经其 api 传递；⚠ 伞包 `latex` 是 0.0.1 占位禁用），须打补丁才转 vendor（规则同 ①）。自研适配层 = `com.mine.mio.core.renderengine.latex.LatexEngine.kt`：`LatexFormula`（块级渲染原语）+ `LatexInlineMeasurer`/`rememberLatexInlineMeasurer`（行内同步测量 + LRU 缓存，失败 null → 调用方降级字面量）；**`com.hrm.*` 类型只准出现在适配层文件内**，feature 层零接触。引擎特性：增量解析器（流式半截公式不抛）、未识别命令错误色渲染（可见失败）、KaTeX 字体族 AAR 内置零配置。五项验证：流式容错/版本耦合/真实语料（解析级）✓ = `feature:chat` LatexStreamingToleranceTest（5 例，44/44 全绿）；渲染保真/性能 ✓ 真机验收通过（2026-09-19）。旧 jlatexmath 实现**已铲除**（MathTextJLatexMath.kt 删除 + 三坐标自 toml/build.gradle.kts 移除，2026-09-19 用户明令）。

---

## 9. `core:workenv`（AI 工作环境引擎 · 文件面 + Linux 面）

**工作区只提供文件访问范围和内置工具。** 工作区的私有文件根固定挂载到 proot 的 `/workspace`。开启全文件访问且 Android 已授权时，自动将共享存储挂载为 `/ext`。关闭开关或失去系统授权时省略该挂载，访问范围回到容器内。挂载范围由工作区配置与系统授权决定，工具准入和审批由工具分发层负责。

**工作目录归会话。** 绑定时会话以 `/workspace` 为起点，用户在会话内手动切换到访问范围内的目录。工作区配置只设置访问范围。切换会话目录不改挂载，单次命令的 `cwd` 或 `cd` 只影响该命令。绑定工作区只关联该区提供的文件、搜索与命令工具，其他会话能力继续由各自的配置和策略管理。

工作区资产由目录树 `filesDir/workenv/envs/<id>/` 持有，包括 `meta.json`、`files/`、`rootfs/` 和 `rootfs.meta.json`。会话绑定及其工作目录归会话运行上下文，项目宏及 Skill 从会话能访问的目录取值，动态内容由预设的有效摆位决定。参见 [工作环境实现](../docs/工作环境实现.md#101-会话工作目录与动态宏)。

| 代码归属 | 职责 |
|---|---|
| `filecore/`、`probe/` | 路径解析、文件操作、rg 与 Kotlin 搜索、执行能力探测 |
| `store/`、`linuxenv/` | 工作区资产、每区 rootfs 安装与状态、proot 兼容环境、命令执行与后台作业 |
| `tool/` | 十四个 `workenv_*` 工具，解析本次工作区和实际资源，执行并返回结果 |
| `di/` | Engine、工作环境仓库和授权资源来源装配 |

审批与会话撤销见 [Harness 会话权限实现](../docs/Harness会话权限实现.md)。安装、挂载和工具行为见 [工作环境实现](../docs/工作环境实现.md)，局部开发规则见 [WorkEnv CLAUDE.md](../../core/workenv/CLAUDE.md)。

---

## 10. 一句话总结

**壳 `app` + 功能层 `feature`（chat / settings / provider / assistant / datadetails / tools / netcapture / logcat / preset / worldbook / regex / userprofile / knowledge / workenv / memory / skill / home / datamanage / globalconfig / voice / flow / automation 二十二模块）+ 核心 `core`（model / domain / session / agent / kernel / flow / audio / automation / database / datastore / network / tools / plugin / knowledge / workenv / memory / skill / mobile / backup / renderengine / highlight / editor / a2ui / repository / designsystem）——模块数以 `settings.gradle.kts` 为准（防漂移）；依赖单向 `app → feature/* → core:domain → core:model`（`core:database` 独立零依赖，`core:renderengine` 无内部模块依赖（markdown vendored + 公式外部坐标），`core:highlight` 无内部模块依赖（自研轻量引擎），`core:a2ui` 仅依赖 core:model（独立可删位），`app → 全部 core 装配面`）；每 feature 自持路由与 `strings.xml`；资源进 `res/` 且带前缀；组件按"两次法则"决定归属。**

---

## 11. 模块包前缀速查

包名统一 `com.mine.mio`；模块包前缀：`com.mine.mio`（app）、`com.mine.mio.feature.chat`、`com.mine.mio.feature.settings`、`com.mine.mio.feature.provider`、`com.mine.mio.feature.assistant`、`com.mine.mio.feature.datadetails`、`com.mine.mio.feature.tools`、`com.mine.mio.feature.netcapture`、`com.mine.mio.feature.logcat`、`com.mine.mio.feature.preset`、`com.mine.mio.feature.worldbook`、`com.mine.mio.feature.regex`、`com.mine.mio.feature.userprofile`、`com.mine.mio.feature.knowledge`、`com.mine.mio.feature.workenv`、`com.mine.mio.feature.memory`、`com.mine.mio.feature.home`、`com.mine.mio.feature.datamanage`、`com.mine.mio.feature.globalconfig`、`com.mine.mio.feature.voice`、`com.mine.mio.feature.flow`、`com.mine.mio.feature.automation`、`com.mine.mio.feature.skill`、`com.mine.mio.core.model`、`com.mine.mio.core.domain`、`com.mine.mio.core.session`、`com.mine.mio.core.agent`、`com.mine.mio.core.kernel`、`com.mine.mio.core.flow`、`com.mine.mio.core.audio`、`com.mine.mio.core.automation`、`com.mine.mio.core.database`、`com.mine.mio.core.datastore`、`com.mine.mio.core.network`、`com.mine.mio.core.tools`、`com.mine.mio.core.plugin`、`com.mine.mio.core.knowledge`、`com.mine.mio.core.workenv`、`com.mine.mio.core.memory`、`com.mine.mio.core.mobile`、`com.mine.mio.core.skill`、`com.mine.mio.core.backup`、`com.mine.mio.core.renderengine`（其内 vendored markdown 源码保留上游原包名 `org.intellij.markdown`）、`com.mine.mio.core.highlight`（自研引擎，2026-10-05 起零 vendored 代码；前身 vendored 树曾全量统一包名、刻意不留上游原包名例外——2026-09-23 拍板「有了例外就会有第二次例外，越来越多就形成技术债」，历史见 core/highlight/NOTICE.md；⚠ 与 renderengine 的 `org.intellij.markdown` 双轨写法不同，本模块已无双轨）、`com.mine.mio.core.a2ui`（A2UI 愈合器，自研独立可删位，见 §2.1）、`com.mine.mio.core.repository`、`com.mine.mio.core.designsystem`。

---

## 12. `core:session`（会话事件日志 · M0）

> 2026-11-01 新建（用户令「创建任务开始吧」）。目的 = 让行为**可重放**：把「模型当次实际看到什么」逐字节记下来，为 M1 抽核（`core:agent`）与 M2 真相换位做地基。权威方案 = `design/功能/Agent运行时/方案.md`（D1–D9 + 事件表 + 验收门）。

- **形态**：Kotlin JVM `java-library`，依赖 `core:model` + `core:domain`，**零 Room / 零 Android**（可在 JVM 单测里整条链路跑通）。
- **写口**（`core:domain/session/SessionLog.kt`）：`SessionLogSink.append(draft)` 非阻塞入队、**绝不抛**、允许丢——日志是旁路，不得成为生成的故障源。
- **读口**：`SessionLogSource.read(sessionId)` / `promptSnapshot(hash)`；坏行跳过，绝不抛。
- **存储**（`filesDir/session-log/`）：`<sid>.jsonl` append-only，16MB 分段滚动为 `<sid>.<n>.jsonl`（seq 不重置）；`blobs/<sha256>.json(.gz)` = prompt 快照（内容寻址，>8KB gzip）。
- **事件表**（`SessionEventTypes`，信封式 `type + JsonObject`，跨版本可读）：`turn/start` `step/start` `prompt/assembled` `assistant/message` `tool/call` `tool/result` `step/end` `turn/end`。
- **唯一业务入口**：`SessionRecorder`（八法，与事件表一一对应）+ `Noop` 空实现（默认，未装配 = 零开销）。
- **M0 边界**：早期只写不读；**读口已启用**——#81 T10.3 起 wire 消费者的跨进程/重启基线 = 经 `FileSessionLogSource` 重放本日志（不另建第二事件真相）。仍不做 token 级 chunk、不做压缩、不动消息树。真机零 UI 影响。

---

## 13. `core:agent`（Agent 主循环 · M1）

> 2026-11-01 新建。目的 = 把「下一步做什么」从展示层搬进核心，并让循环成为**可被外部投递、可被替换**的对象（旧形态是 `feature:chat` 里的一次函数调用，判据与路线分析详见 `design/功能/Agent运行时/方案.md`）。权威方案 = `design/功能/Agent运行时/方案.md` §7。

- **形态**：Kotlin JVM `java-library`，依赖 `core:model` + `core:domain` + `core:session` + `core:a2ui`，**零 Room / 零 Android**（纯 JVM 可完整单测）。
- **`AgentLoop`**：回合 → 步 → 工具 → 再判定的状态机。职责只有时序与事件；prompt 组装、网络、工具执行、落库全部在 `AgentPorts` 背后。
  - 每步顺序：`inbox.drain()`（steer）→ `step/start` → `prompt/assembled` → `ports.request` → `assistant/message` → `step/end` → 有工具则 `tool/call` + `tool/result` → 回填消息进入下一步。
  - 收口：模型不再要工具，或该步 `concludesTurn`；步数闸 `maxSteps`（默认 64）超限 = 失败收尾。
  - 终局：三条出口一律发 `turn/end`（completed / aborted / failed），**中断也发**。
- **`AgentInbox` 与 `SessionInbox`**。AgentLoop 在步边界领取立即插话，在工具批次后或已上提消息触发的续步中领取兼容的子代理回执。内核持有会话收件箱和 run 边界。
- **`AgentPorts`** 负责组装、模型请求、工具执行、步间预算与回复落库。`receiptContext` 提供当前接收段的归属，`finishSegment` 和 `onStepInputs` 保存当前段并交接下一段的输入。
  - **纪律**：实现方不得在 `request` 内自行落事件——事件统一由循环发，否则重放会重复步。
- **迁移状态**：循环库已落地并单测；**生产路径已切换**——`ChatGenerationRunner` 降为适配层（`ChatAgentPorts` 实现五端口）。**steer 已全链接线**：内核 `inboxFor(sid).steers` → `ChatGenerationHostActions` 消费 + `ChatSteerController` + 发送链 queueNextTurn/promote + composer `QueueCard` 立即档 UI；`AgentLoop` 中断出口经 `AgentLoopListener.onTurnAborted` 上报内核（事件流方言桥 #87 补齐 run 括号事件）。

---

## 14. `core:kernel`（运行调度壳）

内核拥有运行提交、排队、取消与终态。进程级运行时装配 `TurnExecutor`，执行体通过监听接口报告回复身份、相位与终局结果。

- **形态**：Kotlin JVM `java-library`，依赖 `core:model` + `core:domain` + `core:session` + `core:agent`，零 Android / 零 Room。
- **`KernelApi`** 提供正交的实时交互（`runInteractive`）、空闲直跑（`tryStartIfIdle`）、延迟提交（`submit`）、停止/恢复/交接（`stopSession`/`resumeSession`/`interruptAndRunPending`）、临时维护（`withSessionSuspended`）、原子销毁（`destroySessions`）与状态观察接口。
- **`AgentKernel`** 串行执行同一会话，跨会话可并行。每会话全部调度态收敛至单对象 `SessionSlot`（`SessionMode`：`IDLE`/`PREPARING`/`RUNNING`/`STOPPING`/`STOPPED`/`SUSPENDED`/`DESTROYED`），与 `RunState`、`TurnPhase` 构成三套正交状态机。所有忙/停止期 `Send`（含带 `workspaceBindingId` 的后台回投）统一进入 `SessionInbox`，切工作区/改目录维护态退出时还原先前模式并按需丢弃陈旧绑定回投、保留用户排队；UI 与命令门卫共用 `SessionView.isBusy`。实时用户交互（发消息/重试/交互卡片）统一走 `runInteractive` 解锁 `STOPPED`，编辑用户消息仅建新分支不自动发送。
- **`RunSource`** 记录唤醒事实（枚举以代码为准）。宿主授权上下文以 `RunAuthority/RunContext` 沿运行链显式传递，权限不从来源字段或消息正文推导。回执、Goal、插话与独立任务边界见 [运行身份与授权续接实现](../docs/运行身份与授权续接实现.md)。
- **turn/step 可见（T1.5，2026-11-02）**：`AgentLoop` 经 `AgentLoopListener` 在回合/步边界上报，内核把 `activeTurn/activeStep` 写进 `SessionView` 与 `RunRecord`；这是 P2 落盘 in-flight 轮次的唯一数据源。
- **运行态持久化**：`FileKernelStore` 以单一 `Mutex` 串行化冷启动 `load()` 与后台 `drain()` 写盘，管在途账本、收件箱与目标，`RunTerminalRepository` 在主库同事务提交最终回复和 run 终态。内核提交后发布结果。冷启动用主库终态覆盖文件快照的同一 run，把没有终态的在途运行结算为中断并置 `STOPPED(CRASH_RECOVERED)`。执行边界见 [发送请求生命周期](../docs/发送请求生命周期.md#运行终态与冷启动恢复)。
- **已知边界**：per-agent 工具作用域未开（P4）、UI 尚未消费 `SessionView.interrupted`（仅 KernelDebugReceiver 调试打点）。已落地：P3 事件面四闸（AgentHookBus，循环内执行 preStep/request）、P6 UI 投影（`kernel.observe` 消费）；事件面经 #81 T10.1–T10.3 信封化 + wire 编解码 + 快照基线订阅，#87 补齐 run 括号事件与 AG-UI 方言桥（`wire/agui/`）。
