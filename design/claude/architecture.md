# MineChat 架构权威文档

> 本文件 = 架构 / 模块边界 / 依赖方向 / 包结构的**唯一权威详版**（原根 CLAUDE.md §2 + §3 + §10 拆出，2026-09-22）。
> 根 `CLAUDE.md` 只留铁律摘要；改架构 / 加模块 / 动依赖 / 建包前先读本文件。
> ST 四件套接入历史档案见 `design/功能/ST边界/方案.md`（2026-11-08 立法退役，内容冻结保留）。

---

## 1. 项目定位

**MineChat = Android 上的 Agent Harness（以 Agent 运行器为核心）**（Android / Kotlin / Jetpack Compose）。

- **核心 = Agent 运行器**：模型 + 工具面 + 执行沙盒 + 会话，构成一个能连续执行任务的 harness；`chat` 是它的**主界面（第一消费面）**，不是它的定义。
- **提示词注入层 = 借鉴酒馆**：主流 harness 的提示词是写死骨架、改不了；MineChat 接 SillyTavern 四件套（预设 / 世界书 / 正则 / 角色卡）作为**可编辑注入 DSL** 的参照实现，行为以 ST 源码为最高参照（对拍立法已随 Agent 转型退役，见本节末）。
- **角色扮演 = 产出场景之一**：不是产品目的，也不是能力天花板；提示词与工具面都归用户（见 `design/功能/Agent形态/方案.md` D7）。
- **ST 边界 ≠ 产品边界**：四件套只是「注入层怎么接」的参照（历史档案 `design/功能/ST边界/方案.md`，立法已退役），不约束产品形态。

核心链路（chat 面）：用户输入 → 提示词管线拼装 prompt → SSE 流式请求 → 逐字累积渲染 → 落库（消息树/可重生成）。
harness 面（已投产）：会话 → Agent 回合 → 工具/沙盒 → 落库/投影（core:session / core:agent / core:kernel 三件套承载，见 §12–14）。

---

## 2. 分层架构（强制）

```
MineChat/
├── app/          # ① 前端壳（presentation）：DI 装配 + 导航 entryProvider 组装 + 应用级资源
├── feature/      # ② 功能模块（presentation）：每个页面一个 android-library，自持路由 + VM（chat/settings/provider/assistant/datadetails/tools/netcapture/logcat/preset/worldbook/regex/userprofile/knowledge/workenv/memory/skill/home/datamanage/globalconfig/flow/voice/automation）
└── core/         # ③ 核心（business + data + shared，按依赖分层递进）
    ├── model/          #   领域模型（纯 Kotlin · java-library，零 Android 依赖）
    ├── domain/         #   业务：仓库接口 + 提示词管线 + ChatSelection（宏引擎已纯 Kotlin 落地 prompt/macro）
    ├── session/        #   会话事件日志（M0）：append-only JSONL + prompt 快照（内容寻址）+ 读口/写口/记录器，零 Room/Android（见 §12）
    ├── agent/          #   Agent 主循环（M1）：回合/步/工具状态机 + inbox + 五端口，纯 JVM 零 Android（见 §13）
    ├── kernel/         #   运行调度壳（P1）：提交/排队/取消/observe + 运行态落盘恢复，纯 JVM（见 §14）
    ├── flow/          #   流程引擎：FlowGraph DAG 链调度 + 校验/归一，每场节点协作 = 一次受限 AgentLoop（纯 JVM）
    ├── database/       #   数据：Room 持久化（db/entity/dao，独立不依赖 model）
    ├── datastore/      #   数据：DataStore 设置（依赖 model）
    ├── network/        #   数据：网络（SSE / 远端模型目录 / 嵌入·精排客户端，依赖 domain+model）
    ├── tools/          #   工具引擎：MCP 客户端 + 本地工具组（catalog/dispatcher 实现，依赖 domain+model）
    ├── plugin/         #   插件引擎：Rhino 沙箱（ClassShutter 全拒 + 指令预算 + 墙钟超时 + 白名单桥；纯 JVM，见 §2.1）
    ├── knowledge/      #   知识库引擎：RAG 形态 A（独立桶 knowledge.db + 切块/嵌入/余弦/精排/search_knowledge，见 §5）
    ├── workenv/        #   AI 工作环境引擎：L0 纯 Kotlin 文件沙箱 + L1 静态二进制（PathGuard / 双轨搜索 / envs 目录树即真相，见 §9）
    ├── audio/         #   录音能力：AudioSource 接口 + AudioRecorder（WAV 封装，纯协程零项目依赖）
    ├── memory/         #   记忆引擎：独立桶 memory.db（文件库/会话现场卡/整理进度三表，scope 复合键天然三域）+ memory_* 四件工具（scope 缺省 assistant）+ 两路沉淀（会话路 = 卡+角色库双产物一次跑 / 全局路 = 跨会话 [stated]+/world/；M3 并二，方案 = design/功能/记忆/方案.md + M2方案.md + M3方案.md）
    ├── skill/          #   技能引擎：全局文件资产 filesDir/skills（Agent Skills 开放标准宽容子集）+ SkillRepository 实现 + skill/skill_list 工具（全文回传显式注入；成品文档 = design/docs/技能实现.md）
    ├── mobile/         #   手机自动化操控引擎（Mobile use）：AccessibilityService 薄壳 + MobileBridge + mobile_* 二十件工具（感知/手势/控件/wait_for + 视觉通道 + ADB 通道）；方案 = design/功能/MobileUse/方案.md
    ├── automation/    #   自动化引擎：事件/时间触发（cron）→ Safety 闸门 → RunEngine → run 记录；内置系统任务（记忆沉淀等）经 TaskRunner 接口接入
    ├── renderengine/   #   渲染引擎：vendored JetBrains/markdown（原包名 + CJK 强调/表格/货币补丁）+ 公式适配层 latex/（huarangmeng/latex，见 §6）
    ├── highlight/      #   代码语法高亮：自研轻量词法扫描器（无状态线性扫描 + 每语言一文件；2026-10-05 退役 vendored 树，纯 Kotlin JVM 零依赖，5 门语言；历史见其 NOTICE.md）
    ├── a2ui/           #   A2UI 愈合器（自研独立可删位）：流分裂器 + 信封读取器两纯函数件（哨兵常量住 core:model；官方出 Kotlin Agent SDK 时整删换 adapter，见 §2.1）
    ├── repository/     #   数据：仓库「实现」（实现 domain 接口 + Mappers，汇聚 database/datastore/network）
    ├── backup/         #   数据备份引擎：三库文件级快照/恢复 + .mcb 加密容器 + 恢复状态机（消费面 = feature:datamanage）
    └── designsystem/   #   设计系统（theme/component/icon/assets）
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
| `core:kernel` | 运行调度壳：提交/排队/取消/observe/运行态落盘恢复，循环经 LoopFactory 注入（见 §14） | 认识任何业务端口、碰 Android |
| `core:flow` | 流程引擎：FlowGraph DAG 链调度（FlowEngine/Validator/Normalizer），节点协作与历史取段经宿主注入接口 | 碰 Android/UI、绕过 FlowGraphValidator 直跑 |
| `core:audio` | 录音能力：AudioSource 接口 + AudioRecorder（WAV 封装，纯协程） | 碰 Android/项目模块（零依赖叶子） |
| `core:automation` | 自动化引擎：事件/时间触发 → Safety 闸门 → AutomationRunEngine → run 记录；编排不关心任务具体做什么 | 碰 Android/UI、绕过闸门直跑 |
| `core:plugin` | 插件引擎：Rhino 沙箱（互操作关死 + ClassShutter 全拒 + 指令预算 + 墙钟超时 + 白名单桥 = 宿主能力唯一暴露面）+ manifest 解析校验 + PluginManager 安装门（zip-slip 守卫/干跑/撞名拒装）+ 插件工具（ToolSource.PLUGIN，审批默认 ASK） | 碰 Android、开放 Java 互操作、生产路径使用无守卫形态（UnguardedRhino 仅测试引用）、绕过安装门直写 plugins 目录 |
| `core:database` | Room 数据库/实体/DAO（实体为纯 Room + String） | 依赖 core:model、放 UI |
| `core:datastore` | DataStore 设置底层读写（Settings/Selection） | 依赖 database/network、放 UI |
| `core:network` | 网络请求：SSE 流式 + 远端模型目录 + 嵌入/精排 + 图像生成 + 语音 ASR/TTS 客户端 + 抓包采集（debug/：拦截器 + 响应体三通管 + 环形缓冲） | 依赖 repository、放 UI |
| `core:tools` | 工具引擎：MCP 客户端（JSON-RPC/会话）+ 本地工具组（WebGrab 网页抓取 / agent 控制与后台任务 / goal·todo·schedule / ask_user / present / 会话检索·工具检索 / 图像生成·识图 / moegirl·hanime）+ ToolCatalog/ToolDispatcher 实现 | 依赖 app/feature、放 UI |
| `core:knowledge` | 知识库引擎（RAG 形态 A）：knowledge.db 三表 Room + 切块/嵌入/余弦检索/精排 + search_knowledge 工具 + 知识库两仓库实现 | 依赖 app/feature、放 UI、碰主库 |
| `core:workenv` | AI 工作环境引擎（文件面 M1 + Linux 面 M2 + M6 拓展）：L0 文件沙箱（PathGuard/限额/原子写）+ L1 静态二进制（ripgrep / busybox·jq 容器农场）+ L2 proot LinuxEnv（rootfs 安装链 + 常驻会话 shell + 审批闸门）+ **M6 工作区拓展（全局全文件权限 / 子集目录 / 原生 shell 危险模式；activeRoot 统一工具与 /workspace）** + envs 目录树即真相 + 三仓库实现 + `workenv_*` 十四件套 | 依赖 app/feature、放 UI、碰主库、**默认 shell 裸跑宿主**（默认只走 proot；原生 shell 仅显式危险模式、全局且无子集） |
| `core:memory` | 记忆引擎：memory.db 独立桶 + memory_* 四工具 + 两路沉淀 + 注入池宏源（prompt/memory，{{memory_*}}/{{profile_*}} 六宏取值，宏站位由用户显式摆位） | 碰主库、隐式注入（不摆位不注入） |
| `core:mobile` | 手机自动化操控引擎（Mobile use M1+M2+M3）：无障碍服务薄壳 + MobileBridge（enabled 状态流/事件流/**多窗口根**/手势/launch/剪贴板）+ MobileUiTree 瘦身 XML + MobileCapture 视觉通道（MediaProjection 截图回传模型）+ MobileAdb ADB 通道（Shizuku UserService shell uid）+ mobile_* 二十件工具 + MobileStatusRepository 实现 | 依赖 app/feature、放 UI、进 workenv（独立能力面，方案 = design/功能/MobileUse/方案.md） |
| `core:skill` | 技能引擎：全局技能目录 filesDir/skills 文件系统即真相（frontmatter 宽容解析 + 仓库 + skill/skill_list 工具——全文回传显式注入零隐式管线；附属文件读写走 workenv `skills/` 第三根、脚本执行走 workenv_shell 既有审批闸） | 碰 Android、放 UI、新增执行通道、隐式注入 |
| `core:backup` | 数据备份引擎：三库文件级快照/恢复 + .mcb 加密容器 + 恢复状态机（消费面 = feature:datamanage） | 依赖 app、放 UI |
| `core:renderengine` | 渲染引擎：vendored 第三方源码（原包名 `org.intellij.markdown`，可对上游 rebase）+ 自研渲染适配层（`com.mine.minechat.core.renderengine` 包；latex/ 公式适配层 = `com.hrm.*` 唯一接触点） | 依赖 app/feature、放 UI、改 vendored 代码原包名、把自研代码混进原包名树、feature 层直接 import `com.hrm.*` |
| `core:highlight` | 代码语法高亮引擎：**自研轻量词法扫描器**（无状态线性扫描 + 每语言一文件 + 注册表；2026-10-05 整棵删除 vendored highlight.js 移植树并替换为本引擎，历史链路与退役登记 = `core/highlight/NOTICE.md` ②），**包名统一 `com.mine.minechat.core.highlight`**，5 门语言（python / xml / json / kotlin / javascript），加语言 = 加文件 + 注册一行（配方见其 CLAUDE.md 第 5 条） | 依赖 app/feature、放 UI、碰 Android/Compose/Koin（纯 Kotlin JVM · java-library）、**引擎/语法引入跨调用共享可变状态**（并发安全靠无状态构造，守卫 = 其并发测试）、**在该模块放配色或渲染功能**（配色归 `core:designsystem/theme/CodeHighlightColors.kt`，token→AnnotatedString 归 `feature:chat`） |
| `core:repository` | 仓库「实现」（impl 数随 domain 接口面增长、以目录为准 + Mappers，汇聚 database/datastore/network） | 依赖 app、放 UI |
| `core:designsystem` | 设计系统：theme（主题/字体/尺寸/形状）+ component（公共组件）+ icon（自绘 ImageVector）+ assets（品牌 logo SVG） | 依赖 app 或业务/数据模块、碰 DB/网络、写业务规则 |
| `core:a2ui` | A2UI 协议愈合器（自研独立可删位）：A2uiStreamSplitter 流分裂 + A2uiEnvelopeReader 信封读取（哨兵常量住 core:model）；官方出 Kotlin Agent SDK 时整删换 adapter | 依赖 core:model 以外的内部模块、碰 Android、放 UI |

### 2.2 依赖方向（禁止反向 / 循环）

```
app ──→ feature/*               （依赖功能模块：entryProvider 组装其路由 + includes 其 module）
app ──→ core:domain             （用模型 + 仓库接口 + ChatSelection）
  └──→ core:repository          （DI 注入仓库实现：repositoryModule 汇聚 database/datastore/network）
app ──→ core:designsystem       （主题 / 组件 / 图标 / 品牌 logo 资产）
app ──→ core:tools / core:plugin / core:skill / core:knowledge / core:workenv / core:memory / core:mobile / core:backup / core:automation / core:agent / core:kernel （DI 装配 + ToolCatalog 本地工具汇合：moegirl/hanime/WebGrab/谷歌/图像/agent 控制组/goal/todo/schedule/ask_user/present/会话检索·工具检索 + knowledgeTools(…) + workenvTools(…) + memoryTools(…) + skillTools(…) + mobileTools(…) + pluginTools(…)；core:session / core:flow / core:audio 经 core:agent/core:kernel 传递触达，app 不直接依赖）
feature/* ──→ core:domain       （仓库接口 + ChatSelection + 领域模型）
          ──→ core:model        （领域模型）
          ──→ core:designsystem （主题 / 组件 / 图标）
feature/chat ──→ core:renderengine （vendored markdown 渲染引擎，唯一消费方）
feature/chat ──→ core:highlight    （代码语法高亮引擎，唯一消费方）
feature/chat ──→ core:a2ui         （A2UI 愈合器——消费方之一；另有 core:domain/core:agent）
feature/* ✗──→ app / 其它 feature（禁止反向 / 禁止 feature 间互依赖）
core:repository ──→ core:domain            （实现接口）
               ──→ core:database/datastore/network （可用的数据叶子）
core:network ──→ core:model + core:domain  （实现接口 + 用模型）
core:session ──→ core:model + core:domain  （实现会话日志：写口/读口；Kotlin JVM 零 Android，见 §12）
core:agent ──→ core:model + core:domain + core:session + core:a2ui （主循环状态机 + 端口；纯 JVM，见 §13）
core:kernel ──→ core:model + core:domain + core:session + core:agent （run 级调度壳：会话串行/跨会话并行/取消/observe；纯 JVM，见 §14）
core:flow ──→ core:model + core:agent （流程引擎：DAG 链调度，节点协作与历史取段经 FlowCollabRunner/FlowHistorySource 宿主注入）
core:audio ──→ 无内部模块    （录音 + WAV 封装，纯协程 JVM）
core:automation ──→ core:model + core:domain （触发/闸门/RunEngine；任务体经 TaskRunner 接口接入，编排不关心具体做什么）
core:plugin ──→ core:domain （Rhino 沙箱 + manifest/manager/插件工具：纯 Kotlin JVM · java-library，外部坐标 org.mozilla:rhino + kotlinx-serialization/coroutines；方案 → design/功能/插件生态/方案.md）
core:tools ──→ core:model + core:domain    （实现接口 + 用模型：MCP/本地工具引擎）
core:knowledge ──→ core:model + core:domain （实现知识库两接口；Room 独立桶 knowledge.db 自持，不碰主库）
core:workenv ──→ core:model + core:domain （实现工作环境接口：WorkEnv/WorkEnvFile 已落地 + LinuxEnv M2 T14 落地；存储 = filesDir/workenv 目录树即真相，无 Room、不碰主库）
core:memory ──→ core:model + core:domain （实现 MemoryRepository + MemoryConsolidationScheduler：Room 独立桶 memory.db 自持不碰主库；memory_* 四工具〔scope 缺省 assistant〕+ 两路沉淀〔会话路 SESSION 键 = 卡+角色库双产物 / 全局路 GLOBAL 键 = [stated]+/world/〕；**零隐式注入 = 宏站位由用户显式摆位**：记忆内容经 `prompt/memory` 注入池（MemoryPools 三级×两栏 6 池）供给 {{memory_*}}/{{profile_*}} 六宏取值，不摆位不注入；方案 = design/功能/记忆/方案.md + M2方案.md）
core:mobile ──→ core:model + core:domain （实现 MobileStatusRepository；AccessibilityService 薄壳 + MobileBridge + MobileUiTree 瘦身 XML + MobileCapture 视觉通道〔MediaProjection FGS〕+ MobileAdb ADB 通道〔Shizuku UserService，外部坐标 dev.rikka.shizuku〕+ mobile_* 二十件工具〔组 MOBILE_TOOL_ID，经 mobileTools(…) 汇入 app ToolCatalog；adb_shell 走 ASK 审批〕；服务未启用统一回引导错误，❌ 前缀归工具层；方案 = design/功能/MobileUse/方案.md）
core:skill ──→ core:model + core:domain （实现 SkillRepository + skill/skill_list 工具：全局技能目录 filesDir/skills 文件系统即真相；Agent Skills 开放标准宽容子集 frontmatter；全文回传 = 显式注入零隐式管线；附属文件经 workenv skills/ 第三根读写、脚本经 workenv_shell 执行；方案 → design/功能/工具补全/方案.md D8 增补版 + 成品 = design/docs/技能实现.md）
core:backup ──→ core:model + core:domain + core:database + core:datastore + core:memory + core:knowledge （三库文件级快照/恢复，消费面 = feature:datamanage）
core:renderengine ──→ 无内部模块    （markdown 侧 vendored 零依赖；公式侧仅外部坐标 latex-renderer + Compose 基础设施）
core:highlight ──→ 无内部模块    （自研轻量引擎：纯 Kotlin JVM · java-library，零依赖）
core:datastore ──→ core:model
core:database ──→ 无            （纯 Room + String，独立，不依赖 core:model）
core:domain ──→ core:model + core:a2ui （api 暴露领域模型 + A2UI 愈合器，经其传递可见）
core:a2ui ──→ core:model       （A2UI 愈合器：自研独立可删位，纯 JVM 零 Android）
core:designsystem ──→ core:model
core:model ──→ 无               （纯 Kotlin · java-library，零依赖）
```

---

## 3. 包结构：`app` + `feature`（前端/presentation）

`app`（壳，包名 `com.mine.minechat`）只做 DI 装配 + 导航组装 + 应用级资源：

```
app/src/main/
├── AndroidManifest.xml
├── java/com/mine/minechat/
│   ├── MineChatApp.kt / MainActivity.kt
│   ├── di/AppModules.kt          # Koin 装配：appModule（single ChatSelection + BootstrapService + **single AgentKernel（standalone + FileKernelStore + recover，T9.4 装配上移）** + TodoListStore/AgentEventBus/SubagentLiveBus/QuestionBus/SpeechService/PluginManager 六单例 + single<ToolCatalog>（工具装配上移 app：本地工具组 + knowledgeTools(…) + skillTools(…) + mobileTools(…) 汇合）+ SkillRepositoryImpl(filesDir/skills) 单例 + includes(22 个 feature module + toolModule + knowledgeModule + workenvModule + memoryModule + mobileModule + dataBackupModule + automationModule)）
│   ├── navigation/               # AppNavHost（entryProvider 组装各 feature 路由↔Screen + 主页缩放基建（HomeZoomAnchor 锚点下发；进度改由 nav3 每内容子转场提供）+ 转场三 spec 按 Scene.key 分流（chat↔home 走 HomePush/HomePop 零视觉时长载体）+ 出入栈崩溃双守卫；设置家族、助手全家族与全局酒馆三件套三组 entry 拆至同包 SettingsNavEntries/AssistantNavEntries/TavernNavEntries）+ NavTransitions（转场；含主页专项载体）+ HomeZoom（缩放驱动：pageVisibility 在场度 + chatVisibility/homeVisibility 分向时长 + ChatZoomPane/HomeZoomPane 两页缩放容器 + TransitionInputBlocker 转场期输入拦截）——主页真换页 2026-09-22：home 为 nav3 一等路由页，原 HomeOverlayScene 覆盖层已删（同路由双渲染 = release 崩溃「Key HomeRoute was used multiple times」根因）
│   └── infra/BootstrapService.kt # 启动播种（ChatSelection 已上提 core:domain）+ 启动逻辑恢复链（2026-09-21：设置「启动时回到原会话」开 = 校验指针会话存在且归属当前助手后 restoreSession；关/失效 = 懒播种；助手回填走 restoreAssistant 纯内存，任何分支不建空会话；2026-10-15 根治：权威键悬空（指向已删助手）当空走兜底、兜底取首/播种判空一律 assistantsNow 直查——读 Flow 快照会拿 upsert 前旧值 = 兜底静默跳过）
└── res/                          # 应用级资源（values/strings.xml 仅 app_name；drawable/mipmap/theme 启动资源）
```

`feature/<name>`（22 个功能模块〔数量以 `settings.gradle.kts` 为准，防漂移〕，包 `com.mine.minechat.feature.<name>`，每模块 = 一个 android-library）：

```
feature/<name>/
├── build.gradle.kts              # namespace com.mine.minechat.feature.<name>；依赖 core:model/domain/designsystem（provider 另加 reorderable）
├── src/main/AndroidManifest.xml  # 空壳 <manifest/>
└── src/main/
    ├── java/com/mine/minechat/feature/<name>/
    │   ├── …页面 .kt             # Screen/UiState/ViewModel + component/ 私有子组件
    │   ├── navigation/<Name>Route.kt  # 本 feature 的 @Serializable 路由（NavKey）
    │   └── di/<Name>Module.kt         # viewModelOf 装配（appModule includes 汇聚）
    └── res/values/strings.xml    # 本模块文案（R 命名空间隔离，每模块一份）
```

19 模块（历史计数，现 22 以 settings.gradle.kts 为准）：`chat`（聊天核心）/ `settings`（设置·个性化）/ `provider`（提供商）/ `assistant`（助手）/ `datadetails`（数据详情）/ `tools`（本地工具 + MCP + 知识库绑定）/ `netcapture`（网络抓包调试）/ `logcat`（系统日志抓取调试）/ `preset`（ST 提示词预设）/ `worldbook`（世界书，全局与助手级共用）/ `regex`（正则脚本，全局与助手级共用）/ `userprofile`（用户资料：头像 / 名称 / 用户设定，入口在聊天抽屉底部用户区，与抽屉经 UserProfileSharedKeys 共享元素转场）/ `knowledge`（知识库：RAG 形态 A 管理两页——列表 + 详情文件/配置两 TAB，入口在设置功能配置 MCP 下方）/ `home`（主页：聊天页双击输入栏居中胶囊进入；2026-09-22 用户拍板**真换页**——home 是 nav3 一等路由页（SinglePane），缩放/淡入由 app 壳 HomeZoomPane 按本页「在场度」（nav3 每内容子转场）演：自胶囊锚点 0.72 长出 + 快速淡入、离场镜像回放（2026-09-21 拍板拆共享元素飞行改整页缩放，视觉保留）；底部导航栏三槽位（房子/+/设置），点 + 出栈回聊天页）/ `workenv`（工作环境管理三页，见 §9）/ `memory`（记忆管理三页）/ `skill`（技能管理三页：列表 + 详情文件资产 + 文件编辑；入口在设置功能配置知识库下方、记忆上方，成品 = design/docs/技能实现.md）/ `datamanage`（数据管理单页：三库备份导入和导出）/ `globalconfig`（全局配置：三层配置 GLOBAL 层种子页——新建助手的出厂默认参数，入口在设置·通用设置·偏好设置下方；方案 → `design/功能/全局配置/方案.md`）/ `voice`（语音服务：云端 TTS / ASR 接入配置页；本地 ASR 模型接入后仍在本页选服务来源，不另开页；入口在设置·功能配置；方案 → `design/功能/语音服务/方案.md`）/ `flow`（流程管理两页：列表 + 画布编辑器〔FlowCanvas 节点/边编辑与 FlowActionSheet〕；流程 = FlowGraph DAG，执行走 feature:chat FlowTurnService）/ `automation`（自动化管理单页：时间/事件触发任务与运行记录，触发引擎在 core:automation，入口在设置·功能配置）。

依赖方向 `feature/* → core:domain + core:model + core:designsystem`，**禁止 feature → app、禁止 feature 间互依赖**。

### 3.1 `feature/chat` 生成宿主（进程级保活，2026-09-25 用户裁定「进程内保活」）

`ChatGenerationHost`（Koin `single`，进程级）承接**全部生成态与业务编排**，`ChatViewModel` 退化为按 nav entry 创建的门面（只转发）。三件产物：

- **保活**：生成跑在宿主自己的 `scope`（`SupervisorJob + Main.immediate`，随进程、不随页面），切会话 / 进 Home 真换页 / 退后台 / VM 重建都不中断；进程被系统回收仍会中断（不上前台服务，用户已接受）。
- **按会话的生成态**（`_live` 注册表 + `ChatLiveGeneration.withLive`）：`generating` / 流式气泡由「当前显示会话」派生 ⇒ 旧「走开即停」守卫（`cancelGenerationIfLeaving`）**整块删除**，它当年修的两个病灶（幽灵气泡 / 别的会话生成吞掉本会话发送）改为结构性消除。
- **单一写者**：`_uiState` 存**基底**（DB/缓存快照 + 草稿/附件/顶栏/sessionId），`_live` 只由 `ChatTimelineWriter` 写，对外的 `uiState` 是二者 `combine` 的派生；`generating` / `awaitingFirstToken` 任何地方都不得直写。

在飞生成与各动作各有专类，宿主只做串联（协作类索引，改接线前先看这里）：**内容** `ChatTimelineWriter`、**生命周期** `ChatGenerationLauncher`、**通知（Phase 2）** `ChatGenerationNotifier`、**发送链** `ChatSendCoordinator`（链路时序契约逐字留在该类 KDoc）、**消息级操作** `ChatMessageOps`、**重生成** `ChatRegenerator`、**生成管线** `ChatGenerationRunner`（惰性：首次生成才实例化并解析六件套）、**上下文压缩（阶段 4）** `ChatCompressor`（惰性：首次发送或首次点「立即压缩」才实例化并解析网络三件套）。

⚠ **装配约束**：宿主在首帧由 Koin 首次求值 ⇒ `providerRepo` / `chatStreamRepo` / `toolCatalog` / `toolDispatcher` / `toolDescriptionRepo` / `promptAssembler` 与生成管线、压缩引擎一律 `Lazy`，否则 `knowledge.db`、嵌入/精排 OkHttp、工具组装、ST 提示词管线全被拉回冷启动首帧（见 `di/ChatModule.kt` 装配注释）。

---

## 4. 包结构：`core:domain`（业务，包名 `com.mine.minechat.core.domain`）

> `core:domain` 采用 **java-library** 类型（Kotlin JVM + java-library 插件），纯业务逻辑，**不碰 Context / Room / 网络 / UI**；宏引擎已以**纯 Kotlin** 落地（`prompt/macro`，无 QuickJS——ST 宏语义可直接复刻，无需嵌 JS 引擎）。领域模型已上提 `core:model`。当前含仓库接口 + 助手生命周期用例 `assistant/`（AssistantCardImport 导卡级联 / AssistantDeletion 删助手级联，自 feature:assistant VM 下沉的可测用例）+ 工具循环预算 `toolloop/`（ToolLoopBudget 估算 / ToolLoopCompactor 轮间清旧压缩，自 feature:chat 下沉）+ 开场白播种域规则 `greeting/`（GreetingSeeder 候选裁决/逐条独立宏解析/守卫落库 + GreetingPreview 预览态值对象，自 feature:chat ChatGreetingSeeder 下沉；竞态编排与 UI 投影留 feature 侧）+ 提示词组装 `prompt/`（card / macro / regex / worldbook / preset / pipeline / memory 七子包已落地，行为以 ST 源码为最高参照逐字节对拍；budget / instruct 预留）+ 任务代理底座 `task/agent/`（TaskAgentRunner 唯一运行时 + TaskAgentSpec 声明〔含 toolContext = 工具执行协程上下文，runner 只透传不解读；方案 → design/功能/任务代理/〕，2026-10-21 落地）+ 工具面 `tool/` 里的 **AgentSessionContext**（派发上下文协程元素 `(sessionId, replyId)`：谁发起带工具的回环谁携带，agent_run 的父归属与出生锚从这里读、**不读全局选中**——2026-10-22 归属修正根治切会话串台/孙代冒充兄弟两案，取证与设计 → design/功能/工具异步/方案.md 修订块）。

```
core/domain/src/main/java/com/mine/minechat/core/domain/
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
    ├── memory/      #   记忆注入池（MemoryPools 三级×两栏 6 池 + MemoryPoolBuilder；{{memory_*}}/{{profile_*}} 六宏取值源，由 ChatPromptAssembler 装配，MineChat 原生扩展不碰四件套语义）
    └── pipeline/    #   编排器（PromptBuilder.build → PipelineResult，产提供商无关的 List<PromptMessage>；wire JSON 在 core:network）
```

---

## 5. 包结构：数据叶子 + 实现（`core:database` / `core:datastore` / `core:network` / `core:repository`）

> 原单模块 `data` 拆成 4 个叶子模块：`database`（Room）、`datastore`（DataStore）、`network`（网络）、`repository`（实现汇聚，依赖前三个 + domain + model）。旧 `mcp` / `rag` / `image` 目录未落地（远期预留，届时再建模块）。

### 5.1 `core:database`（持久化，包名 `com.mine.minechat.core.database`）

```
core/database/src/main/java/com/mine/minechat/core/database/
├── db/MineChatDatabase.kt  # Room 数据库（18 表，**当前版本以代码 `version` 参数为准**——易漂移数字本文件不写死；★ schema 变更 = bump version + 清库重建、**不写迁移**，见本节末「预览期破坏性口径」；`exportSchema = false` 不导出 schema；RAG 知识库另走独立桶 knowledge.db）
├── entity/                 #   18 实体：Assistant/Provider/Model/Session/Message(★树节点)/MessagePart 六基础表 + McpServer + Preset/PresetEntry + WorldBook/WorldBookEntry + RegexScript/RegexGroup + AssistantWorldBook/AssistantRegexScript 交叉表 + Flow/Automation/ConfigSnapshot 三配置表；AssistantEntity 含 knowledge_base_id 知识库软引用列（''=未绑定，删库不回清）与上下文压缩四列（compress_model_id 软引用 / compress_trigger_percent 默认 0=关闭自动 / compress_keep_percent 默认 30 / compress_target_tokens 默认 1000）；MessagePartEntity 含 folded_from_id/folded_to_id 两可空列（仅 type='summary' 摘要分片用）；MessageEntity 含 token 六列——`prompt/completion/cached_tokens` = 本次生成累计（2026-10-17 语义）+ `last_prompt/completion/cached_tokens` = 最后一轮请求真实值（2026-10-22 上下文环）；WorldBookEntryEntity 含 case_sensitive/match_whole_words ST matchKeys 条目匹配选项两列；ModelEntity 含 context_tokens 模型级上下文窗口列（`0` = 未手填 ⇒ 消费侧按 `DEFAULT_CONTEXT_TOKENS` = 262000 生效；★ 消费方 = 自动压缩分母 + 工具循环预算）；⚠ 全项目**五列**声明了 `@ColumnInfo(defaultValue)`（`model.wire_id` / `model.context_tokens` / `assistant.compress_trigger_percent` / `assistant.compress_keep_percent` / `provider.provider_kind`）⇒ 只有这五列的 DEFAULT 由 Room schema 校验硬比，其余各列默认值不参与校验）；ProviderEntity 含 `provider_kind` 列（MODEL / VOICE，默认 MODEL，**语音渠道与通用提供商显式分家**）
├── dao/                    #   15 DAO（MessageDao 管树·版本；AssistantRefDao 管助手交叉引用）
└── di/                     #   DatabaseModule.kt（databaseModule：Room 实例 + 15 DAO 单例；清库兜底口径见本节末）
```

**★ 预览期破坏性口径**（本条为唯一权威详版；根 `CLAUDE.md` §0「首要三原则」第 1 条只留结论）：

- schema 变更 ⇒ **bump `version` + 清库重建**，**不写迁移**。但 **bump 仍然必须做**：Room 的清库兜底只在「版本对不上」时触发，**版本没变而列变了会直接抛 schema 校验异常**，`fallbackToDestructiveMigration` 不救这种。
- **迁移链已整体退役**：`Migrations.kt` / `MigrationsLegacy.kt` / 三个迁移测试（Chain / Data / RebuildData）全部删除——有清库兜底后它们**永无执行机会 = 纯死代码**；原「重建表期外键关着」「Migration DEFAULT ≡ 实体默认 ≡ core:model 常量」等迁移期契约随之作废（历史见 ChangeLogs）。
- 与 `core:knowledge` 的 knowledge.db **同款口径**（那里一直是 destructive，理由=派生数据可重建）；两库不再「不同轨」。
- **代价（知情项）**：**每次 schema 变更 = 用户数据归零**（助手 / 预设 / 世界书 / 聊天记录）。用户已拍板接受（开发预览期，见根 `CLAUDE.md` §0）。
- **转正式版前必须重建迁移链**：届时从当时的 schema 重新起链即可，历史链不需复活。

### 5.2 `core:datastore`（DataStore 设置，包名 `com.mine.minechat.core.datastore`）

```
core/datastore/src/main/java/com/mine/minechat/core/datastore/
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

### 5.3 `core:network`（网络，包名 `com.mine.minechat.core.network`）

```
core/network/src/main/java/com/mine/minechat/core/network/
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

### 5.4 `core:repository`（实现，包名 `com.mine.minechat.core.repository`；下列树为代表性条目，全量文件以目录为准）

```
core/repository/src/main/java/com/mine/minechat/core/repository/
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

> `core` 拆 **24 个子模块**（数量以 `settings.gradle.kts` 为准，防漂移）：`model`（领域模型）、`domain`（业务 + 接口，见 §4）、`session`（会话事件日志，M0，见 §12）、`agent`（Agent 主循环，M1，见 §13）、`kernel`（运行调度壳，P1，见 §14）、`flow`（流程引擎）、`audio`（录音能力）、`automation`（自动化引擎）、`database` / `datastore` / `network`（数据叶子，见 §5）、`tools`（工具引擎：MCP + 本地工具）、`plugin`（插件引擎：Rhino 沙箱，方案 → design/功能/插件生态/方案.md）、`knowledge`（知识库引擎，见 §7）、`workenv`（AI 工作环境引擎，见 §9）、`memory`（记忆引擎）、`skill`（技能引擎：全局文件资产 + skill/skill_list 工具，成品 = design/docs/技能实现.md）、`mobile`（手机自动化操控引擎：无障碍/视觉/ADB 三通道 mobile_* 二十件，方案 → design/功能/MobileUse/方案.md）、`backup`（数据备份引擎，消费面 = feature:datamanage）、`renderengine`（渲染引擎，见 §8）、`highlight`（代码语法高亮，自研轻量引擎，历史溯源见其 NOTICE.md）、`a2ui`（A2UI 愈合器，自研独立可删位，见 §2.1）、`repository`（实现汇聚，见 §5.4）、`designsystem`（设计系统）。

### 6.1 `core:model` — 领域模型（纯 Kotlin · java-library，零 Android 依赖）

```
core/model/src/main/java/com/mine/minechat/core/model/   # ★ 领域模型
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

### 6.2 `core:designsystem` — 设计系统（Android library · namespace `com.mine.minechat.core.designsystem` · 依赖 `core:model`）

```
core/designsystem/src/main/
├── assets/icons/                      # 品牌 logo SVG（provider/model 两子目录，存量以目录为准；解析只扫这两子目录，见 ops.md §1.4）
├── java/com/mine/minechat/core/designsystem/
│   ├── theme/                         # 颜色/字体/尺寸/形状/主题（PresetTheme · CustomThemeScheme · Type · Shape · Dimens · ExtendColors · Theme + color/ HCT + preset/ 2 套预设（品牌蓝 + Claude；光谱/马卡龙/莫兰迪/千禧风已删 2026-09-19））
│   ├── component/                     # 公共组件（Vibration · CardGroup · EntityIcon（全局唯一图标派发器：图片/品牌 SVG/首字 + 背景/尺寸/形状 style）· ModelMetaLabel · Tag · EntityCard（全项目列表气泡唯一标准：subtitle/badge/trailing 槽位，禁止私有列表卡变体） · SwipeDeleteCard · SegmentedChoiceRow/SegmentedMultiChoiceRow（M3 分段单/多选，无打勾仅高亮）· SegmentTabRow（页内胶囊页签）· SectionLabel（列表分区主色小标题，预设条目+世界书详情共用）+ 页面骨架 SettingsPage（整页单滚动）/SettingsTabsPage（固定页签+页签内滚，IME inset 骨架统一消费）· SettingsLayout/SettingsCollapsingTopBar/rememberSettingsTopAppBarState + 编辑器 CursorFollowTextField/EditorFields 家族）
│   └── icon/                          # 自绘图标（AppIcons 统一入口 + imagevector/ 原料库）
└── res/values/strings.xml             # 组件字符串（预设主题名×2 / 预设字体名×3 / 模型元数据×8 / 滑动操作×2 / 模型选择×2 / 通用 more / settings_back）
```

> 原 `app/ui/{theme,component,icon}` 与 `app/assets/icons` 已**整体上提至此**（P1 迁移）；`app` 不再持有共享 UI 主题/组件/图标与品牌 logo 资产。

---

## 7. `core:knowledge`（知识库引擎 · RAG 形态 A）

> 独立模块 + **独立桶 knowledge.db**（version=1，三表 knowledge_base / knowledge_document / knowledge_chunk，FK CASCADE 库→文档→块；派生数据可重建，`fallbackToDestructiveMigration` 属**有意为之**——与主库现行预览期口径**同款**，见 §5.1 末）。唯一暴露面是显式工具 `search_knowledge`（R1：检索结果只走 Tool.invoke 文本通道回炉，**零隐式注入 prompt 管线、与 ST 四件套零接触**，纪律见 `core/knowledge/CLAUDE.md`）。权威方案档案：`design/功能/RAG检索/方案.md`（v3.1，一期已实施 2026-09-17；二期形态 B 聊天历史 RAG 表结构已预留，纯增量）。局部铁律另见 `core/knowledge/CLAUDE.md`。

```
core/knowledge/src/main/java/com/mine/minechat/core/knowledge/
├── entity/                 #   KnowledgeBaseEntity / KnowledgeDocumentEntity / KnowledgeChunkEntity
├── dao/                    #   KnowledgeBaseDao / KnowledgeDocumentDao / ChunkDao（含 getPendingByDoc 重试补嵌入 / countStale 陈旧检测）
├── db/KnowledgeDatabase.kt # knowledge.db（version=1 · exportSchema · destructive · chunk 含 kb_id 冗余列 + embedding BLOB + model/dim 陈旧检测 + 形态 B 预留列）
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

> 富文本渲染引擎（2026-09-19 新建，脱离旧 markdown 依赖的落地载体；Android library · markdown 侧 vendored 零依赖纯 Kotlin，公式侧 api 传递 `latex-renderer` + Compose 基础设施，无内部模块依赖）。**模块铁律：原包名 = 外来源码（可对上游 rebase），`com.mine.minechat.core.renderengine` 包名 = 自研适配层**——一眼分清哪块代码从上游同步、哪块自己维护。唯一消费方 = `feature:chat`（richtext 管线：parse → HTML → jsoup → Compose）。权威溯源档案：`core/renderengine/NOTICE.md`；局部铁律另见 `core/renderengine/CLAUDE.md`。

**① markdown 引擎（已落地）**：vendored [JetBrains/markdown](https://github.com/JetBrains/markdown)@`70b10b0`（v0.7.4，Apache 2.0，LICENSE 全文随模块）`src/commonMain/kotlin` 全树 96 文件，**保留原包名 `org.intellij.markdown.*`**（消费方 imports 零改动，rebase 上游只覆盖代码行）。改动清单（改动处均有 `[MineChat patch]` / `[MineChat vendored]` 行内标记）：

- `html/CommonDefs.kt` — KMP expect/actual 机械合并为单文件 JVM 实现（上游 commonMain+jvmMain 两份合一，语义逐行一致；⚠ rebase 时须按上游两份源文件**重做合并**，不能直接覆盖）；
- CJK 强调/加粗修复 — `DelimiterParser.kt` + `SequentialParserUtil.kt`（flanking 规则把 CJK 视作词边界，commonmark-spec#650；中文应用刚需）；
- GFM 表格打断段落 — `GitHubTableMarkerProvider.kt`；
- `$` 货币误判防护 — `MathParser.kt`（`$5 … $10` 不再误解析为公式）；
- Kotlin 2.4 兼容 — `toLowerCase()` → `lowercase()` 机械替换（生成态 lexer ×3 + .flex 模板 ×3 同步）。

> 行为基线 = vendored 零依赖纯 Kotlin（见 NOTICE.md）；回归门 = `feature:chat` HtmlPassthroughProbeTest（39/39 全绿 2026-09-19）。**rebase 上游流程**：新版 commonMain 全树覆盖 → 重做 CommonDefs 合并 → 重放三组功能补丁 → 跑探针 + richtext 全量回归（详见 NOTICE.md）。

**② 公式引擎（已落地，2026-09-19）**：[huarangmeng/latex](https://github.com/huarangmeng/latex)（MIT），**直接依赖不 vendor**——Maven Central `io.github.huarangmeng:latex-renderer:1.5.5` 单坐标（`latex-parser`/`latex-base` 经其 api 传递；⚠ 伞包 `latex` 是 0.0.1 占位禁用），须打补丁才转 vendor（规则同 ①）。自研适配层 = `com.mine.minechat.core.renderengine.latex.LatexEngine.kt`：`LatexFormula`（块级渲染原语）+ `LatexInlineMeasurer`/`rememberLatexInlineMeasurer`（行内同步测量 + LRU 缓存，失败 null → 调用方降级字面量）；**`com.hrm.*` 类型只准出现在适配层文件内**，feature 层零接触。引擎特性：增量解析器（流式半截公式不抛）、未识别命令错误色渲染（可见失败）、KaTeX 字体族 AAR 内置零配置。五项验证：流式容错/版本耦合/真实语料（解析级）✓ = `feature:chat` LatexStreamingToleranceTest（5 例，44/44 全绿）；渲染保真/性能 ✓ 真机验收通过（2026-09-19）。旧 jlatexmath 实现**已铲除**（MathTextJLatexMath.kt 删除 + 三坐标自 toml/build.gradle.kts 移除，2026-09-19 用户明令）。

---

## 9. `core:workenv`（AI 工作环境引擎 · 文件面 + Linux 面）

> 独立模块 + **文件系统即真相**存储（`filesDir/workenv/envs/<id>/{meta.json, files/}`，无 Room 桶、不碰主库——主库侧只有 assistant.workenv_id 软引用列（''=未绑定，删工作区不回清）；meta 损坏 = null 不抛；M2 全程主库零迁移）。能力分层：L0 纯 Kotlin 文件沙箱（PathGuard + 限额 + 原子写）/ L1 静态二进制伪装 `lib*.so` 进 jniLibs（ripgrep = grep 引擎，缺席自动回落 Kotlin；busybox+jq = 容器内 /opt/mcbin 农场消费；封装条款 ops.md §1.5）/ L2 proot LinuxEnv（**M2 已落地**：rootfs 全局共享单镜像〔Alpine 注册表代码写死 + sha256 硬验 + failover 四源〕、常驻会话 shell〔坏则降级单发〕、审批闸门〔挂起点内嵌工具 invoke，零管线改动〕；**默认 shell 只走 proot 容器**；**M6 原生 shell = 显式危险模式**：仅全文件授权 + 全局 + 无子集、独立审批键）。唯一暴露面 = 显式工具 `workenv_*` 十四件套（文件八件 + proot shell + 原生 shell + bg 四；结果只走 Tool.invoke 文本通道回炉，**零隐式注入 prompt 管线、与 ST 四件套零接触**，纪律对齐 core:knowledge）。UI 消费面：feature/workenv 三页 + feature/chat 审批弹窗（ShellApprovalDialog + ChatScreen ShellApprovalMount 接线）。权威方案档案：`design/功能/workenv/方案.md`（M1，冻结）+ `M2方案.md`；成品实现文档：`design/docs/工作环境实现.md`；二进制溯源登记：`core/workenv/NOTICE.md`；局部铁律另见 `core/workenv/CLAUDE.md`。

```
core/workenv/src/main/java/com/mine/minechat/core/workenv/
├── filecore/       #   L0 沙箱：PathGuard（canonical+前缀校验，拒 .. 逃逸/绝对路径/兄弟前缀欺骗）/ FileOps（list/read/write/delete/move/import/stats，临时文件+原子替换）/ EditPatcher（old_text 逐字匹配 ≠1 拒绝并报数）/ GlobMatcher（glob→Regex，`{}` 可读拒绝）/ KotlinSearch（回退引擎：NUL 嗅探跳二进制 + 大文件跳过 + 行截断）/ WorkEnvLimits（限额唯一权威）/ WorkEnvFileException（可读中文失败态）
├── probe/          #   L1 探测与运行：BinaryLocator（nativeLibraryDir 内 `lib<tool>.so` 在场+canExecute）/ CapabilityProbe（惰性一次缓存，真 exec --version 3s 超时；proot 两件套齐备才探测；rootfsStatus 每 get() 现取不进缓存）/ RipgrepRunner（argv 数组式零 shell、exit 0/1/≥2 三分、读满即杀 + 15s 总时限、pattern 走 -e 显式位）/ SearchEngines（rg 优先失败即降级 Kotlin，结果尾注 engine）
├── store/          #   存储：WorkEnvMeta（meta.json @Serializable，未知字段容忍）/ WorkEnvStore（目录扫描→Flow，create UUID/rename/delete，id 消毒防路径注入）/ ZipExporter（整包导出 20M 上限）
├── linuxenv/       #   L2 安装链：RootfsRegistry（镜像源表代码写死，用户永不输 URL）/ RootfsDownloader（failover + 超时）/ RootfsInstaller（边下边算 sha256 单遍硬验 + staging 原子换位 + Mutex 拒双跑）/ TarReader·TarGzExtractor（解压三闸安检）/ RootfsPatcher（五修幂等）/ RootfsDoctor（三态判定）/ RootfsMeta / LinuxEnvRepositoryImpl；执行链：ProotCommand（argv 纯函数：四 bind + env -i 净环境 + env 三件必设 + 命令只进容器 sh -c 位置参数 $2）/ HostBinFarm（busybox·rg·jq 符号链接农场）/ ShellSession（nonce 哨兵帧）/ ShellSessionManager（污染降级单发 + TTL + 冷却）/ OneShotRunner（合流 128KB 限额排水）/ ShellExecutor（前置检查门面，基建失败抛 WorkEnvShellException 可读中文无 ❌ 前缀）
├── approval/       #   WorkEnvApprovalGate（ToolApprovalGate 实现：挂卡队列 StateFlow + CompletableDeferred 等待表 + 放行集 envId:toolName 只住内存；挂起点=取消传播点 finally 必撤卡）
├── tool/           #   workenv_* 十四件套（Read/Write/Move/Search 文件八件 + WorkEnvShellTools〔proot〕+ WorkEnvNativeShellTools〔原生 shell〕+ WorkEnvBackgroundTools〔bg 四〕）+ WorkEnvToolContext（四段错误文本 + 失败收敛 ❌ 可读文本绝不抛）+ workenvTools() 聚合（app ToolCatalog 现场组）
├── WorkEnvEngine.kt #  门面（rootFor(envId) / probe / store / search / linuxEnv / shell 六惰性面）
├── WorkEnvRepositoryImpl.kt / WorkEnvFileRepositoryImpl.kt  # 实现 domain 接口（用户侧契约 null/false 绝不抛，异常收敛唯一落点）
└── di/WorkEnvModule.kt  # workenvModule：Engine 单例 + 三仓库绑定 + ToolApprovalGate 单例（工具装配在 app ToolCatalog 现场组，对齐 knowledgeTools 先例）
```

> JVM 单测在 `src/test/`：20 文件 118 例（M1 文件面 7 文件 43 例 + M2 Linux 面 13 文件 75 例：TarGzExtractor 14 / RootfsInstaller 6 / RootfsDoctor 6 / RootfsRegistry 5 / RootfsPatcher 5 / RootfsMeta 3 / ProotCommand 5 / ShellSession 5 / ShellSessionManager 5 / HostBinFarm 4 / WorkEnvApprovalGate 5 / ShellExecutorPrepare 4 / ShellResultText 6）。真机冒烟在 `src/androidTest/`：2 文件 6 例（symlink 4 = Windows 环境性跳过例 + 绝对目标重锚回归；app-uid 探针 2 = 探针全形态真 exec + proot 追踪双闸门〔裸 ptrace 硬门应用内实证 + jq 消费语境可用——jq 为 glibc 静态件，app-uid 裸 exec 必被 zygote seccomp SIGSYS 杀，探针 jq 腿经 proot，2026-10-05〕）。

---

## 10. 一句话总结

**壳 `app` + 功能层 `feature`（chat / settings / provider / assistant / datadetails / tools / netcapture / logcat / preset / worldbook / regex / userprofile / knowledge / workenv / memory / skill / home / datamanage / globalconfig / voice / flow / automation 二十二模块）+ 核心 `core`（model / domain / session / agent / kernel / flow / audio / automation / database / datastore / network / tools / plugin / knowledge / workenv / memory / skill / mobile / backup / renderengine / highlight / a2ui / repository / designsystem 二十四子模块）——模块数以 `settings.gradle.kts` 为准（防漂移）；依赖单向 `app → feature/* → core:domain → core:model`（`core:database` 独立零依赖，`core:renderengine` 无内部模块依赖（markdown vendored + 公式外部坐标），`core:highlight` 无内部模块依赖（自研轻量引擎），`core:a2ui` 仅依赖 core:model（独立可删位），`app → 全部 core 装配面`）；每 feature 自持路由与 `strings.xml`；资源进 `res/` 且带前缀；组件按"两次法则"决定归属。**

---

## 11. 模块包前缀速查

包名统一 `com.mine.minechat`；模块包前缀：`com.mine.minechat`（app）、`com.mine.minechat.feature.chat`、`com.mine.minechat.feature.settings`、`com.mine.minechat.feature.provider`、`com.mine.minechat.feature.assistant`、`com.mine.minechat.feature.datadetails`、`com.mine.minechat.feature.tools`、`com.mine.minechat.feature.netcapture`、`com.mine.minechat.feature.logcat`、`com.mine.minechat.feature.preset`、`com.mine.minechat.feature.worldbook`、`com.mine.minechat.feature.regex`、`com.mine.minechat.feature.userprofile`、`com.mine.minechat.feature.knowledge`、`com.mine.minechat.feature.workenv`、`com.mine.minechat.feature.memory`、`com.mine.minechat.feature.home`、`com.mine.minechat.feature.datamanage`、`com.mine.minechat.feature.globalconfig`、`com.mine.minechat.feature.voice`、`com.mine.minechat.feature.flow`、`com.mine.minechat.feature.automation`、`com.mine.minechat.feature.skill`、`com.mine.minechat.core.model`、`com.mine.minechat.core.domain`、`com.mine.minechat.core.session`、`com.mine.minechat.core.agent`、`com.mine.minechat.core.kernel`、`com.mine.minechat.core.flow`、`com.mine.minechat.core.audio`、`com.mine.minechat.core.automation`、`com.mine.minechat.core.database`、`com.mine.minechat.core.datastore`、`com.mine.minechat.core.network`、`com.mine.minechat.core.tools`、`com.mine.minechat.core.plugin`、`com.mine.minechat.core.knowledge`、`com.mine.minechat.core.workenv`、`com.mine.minechat.core.memory`、`com.mine.minechat.core.mobile`、`com.mine.minechat.core.skill`、`com.mine.minechat.core.backup`、`com.mine.minechat.core.renderengine`（其内 vendored markdown 源码保留上游原包名 `org.intellij.markdown`）、`com.mine.minechat.core.highlight`（自研引擎，2026-10-05 起零 vendored 代码；前身 vendored 树曾全量统一包名、刻意不留上游原包名例外——2026-09-23 拍板「有了例外就会有第二次例外，越来越多就形成技术债」，历史见 core/highlight/NOTICE.md；⚠ 与 renderengine 的 `org.intellij.markdown` 双轨写法不同，本模块已无双轨）、`com.mine.minechat.core.a2ui`（A2UI 愈合器，自研独立可删位，见 §2.1）、`com.mine.minechat.core.repository`、`com.mine.minechat.core.designsystem`。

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
- **`AgentInbox`**：`ConcurrentLinkedQueue`，`offer` 任意线程可调、`drain` 在步边界领取 ⇒ 生成中插话 / 后台回报 / 定时唤醒走同一条路。
- **`AgentPorts`**（五个方法）：`assemble`（ST 管线/压缩）、`request`（网络+流）、`executeTools`、`beforeNextStep`（步间消息再处理：轮间预算/压缩）、`finish`（落库）；另有 `finishSegment`/`onSteerClaimed` 两个缺省口（立即插话分段）。
  - **纪律**：实现方不得在 `request` 内自行落事件——事件统一由循环发，否则重放会重复步。
- **迁移状态**：循环库已落地并单测；**生产路径已切换**——`ChatGenerationRunner` 降为适配层（`ChatAgentPorts` 实现五端口）。**steer 已全链接线**：内核 `inboxFor(sid).steers` → `ChatGenerationHostActions` 消费 + `ChatSteerController` + 发送链 queueNextTurn/promote + composer `QueueCard` 立即档 UI；`AgentLoop` 中断出口经 `AgentLoopListener.onTurnAborted` 上报内核（事件流方言桥 #87 补齐 run 括号事件）。

---

## 14. `core:kernel`（运行调度壳 · P1）

> 2026-11-02 新建（T1.2）。目的 = 把「谁拥有时间轴」从 feature 收归内核：一次运行的**提交 / 排队 / 取消 / 状态**由内核持有，循环由消费者经 `LoopFactory` 注入（内核不认识任何业务端口）。权威方案 = `design/功能/Agent内核/方案.md` §7。

- **形态**：Kotlin JVM `java-library`，依赖 `core:model` + `core:domain` + `core:session` + `core:agent`，零 Android / 零 Room。
- **`KernelApi<I>`**：`submit(RunRequest)→RunId`（**不返回 Future/句柄**）、`cancel(runId)`、`cancelSession(sid)`、`observe(sid): StateFlow<SessionView>`、`await(runId)`、`inboxFor(sid)`、`runs()`、`forget(sid)`（会话删除清账）。
- **`AgentKernel<I>`**：同会话 FIFO 串行（不合并、不拒绝）、跨会话并行；取消两态（在飞 cancel job / 排队摘除）；状态迁移 `synchronized`，执行跑注入 `scope`；`SessionView` 是 UI/排障唯一读口（conflate）。
- **`RunSource`**：`USER / SCHEDULE / JOB / SUBAGENT / EXTERNAL` —— 「谁叫醒的」是一等事实，唤醒源统一后不再伪造用户消息。
- **turn/step 可见（T1.5，2026-11-02）**：`AgentLoop` 经 `AgentLoopListener` 在回合/步边界上报，内核把 `activeTurn/activeStep` 写进 `SessionView` 与 `RunRecord`；这是 P2 落盘 in-flight 轮次的唯一数据源。
- **运行态持久化（P2，2026-11-02）**：`KernelStore` 契约 + `FileKernelStore`（`session-log/runs.jsonl` last-wins + `session-log/inbox/<sid>.inbox.json` 原子写；单消费者 `trySend`、512 行压紧）；`recover()` 把 `RUNNING/QUEUED` 标 `INTERRUPTED` 并置 `SessionView.interrupted`，**不自动续跑**。
- **已知边界**：per-agent 工具作用域未开（P4）、UI 尚未消费 `SessionView.interrupted`（仅 KernelDebugReceiver 调试打点）。已落地：P3 事件面四闸（AgentHookBus，循环内执行 preStep/request）、P6 UI 投影（`kernel.observe` 消费）；事件面经 #81 T10.1–T10.3 信封化 + wire 编解码 + 快照基线订阅，#87 补齐 run 括号事件与 AG-UI 方言桥（`wire/agui/`）。

