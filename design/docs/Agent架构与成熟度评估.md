# Mio Agent 架构与成熟度评估

> **历史审计基线声明（2026-12-02 核注）**：本文正文保留 **2026-11-17（源码基线 `5d4d3fcf`）** 的原始阶段性审计快照，仅供回溯当时问题与整改进度。现行仓库已完成 **三领地 74 模块多平台重构**（`core/*` 26 个纯 JVM/KMP 无头真核 + `client/*` + `platform/android/*` + `feature/*` + `:app` + `:server`）、`core:assembly` 统一无头装配、`MioClient` 单总插座与 `TurnPipelineRegistry` 钩子化底座落地，当前架构真值一律以 [Mio 架构权威文档](../claude/architecture.md) 与 [settings.gradle.kts](../../settings.gradle.kts) 为准。

2026-11-17 · 源码基线 `5d4d3fcf`。评估范围是当时宿主、Agent 业务运行时及 core 能力协作。判断依据包括 Gradle 依赖、生产入口和失败路径、现有单测、JVM 投递实验以及公开基准。评估以项目要求的严格两层架构为准。 [项目架构规则](../claude/architecture.md) · [主聊天与项目架构总览](主聊天与项目架构总览.md)

当前实施及验证见 [P12 台账](../功能/Agent内核/待办清单.md#p12--严格两层架构与无头运行)；2026-11-24 源码协作缺陷与复现见 [Agent 逻辑层协作审计](Agent逻辑层协作审计.md)。下文保留原审计基线。

**Mio 已经具备可独立测试的 Agent 调度器和执行循环。完整生产运行时仍未通过严格两层验收。** AppFunctions 可以经 Android 服务调用内核，但执行装配依赖聊天宿主。部分自动化和后台反馈进一步依赖聊天页面启动订阅。最严重的后果是交叉会话自动化可以记录完成，却没有内核受理该轮。其中两条总线的冷订阅丢失已用编译后的生产类复现。 [外部服务](../../app/src/main/java/com/mine/mio/appfunctions/BaseMioKernelService.kt#L19) · [宿主接线](../../feature/chat/src/main/java/com/mine/mio/feature/chat/di/ChatModule.kt#L77) · [自动化投递](../../core/automation/src/main/java/com/mine/mio/core/automation/engine/AutomationOrchestrator.kt#L194)

聊天页订阅内核的运行事件。内核也提供 `wireEvents`，把同一事件与会话内递增序号、产生时间一起交给订阅者。目前仓库中只有测试订阅此接口。 [事件分发](../../core/kernel/src/main/java/com/mine/mio/core/kernel/KernelRunSignals.kt)

## 1. 两层架构验收

UI 层接收用户意图、调用接口、订阅状态和事件、显示结果。滚动、焦点、草稿、过渡、渲染缓存属呈现状态。逻辑层拥有用例、授权、运行调度、模型与工具决策、消息写入和后台触发。Android `Application`、Service、Room、网络和系统能力可作为逻辑层的宿主与适配器。验收条件是移除 Compose、Activity 和全部 `feature:*` 后，核心用例仍可由非 UI 入口执行，并留下可查询的结果或明确终态。需要用户答复或平台前台宿主的能力，经显式契约报告等待或不可用。 [Android 架构指南](https://developer.android.com/topic/architecture) · [Android UI 层](https://developer.android.com/topic/architecture/ui-layer)

| 检查项 | 裁定 | 生产路径与影响 |
| --- | --- | --- |
| Gradle 静态方向 | 通过 | 52 个 Gradle 项目，其中 27 个 core、23 个 feature、App 及 Baseline Profile 模块。逐模块提取显式 `project()` 引用，未发现依赖环、core 反依赖 feature/app 或 feature 之间互依赖。此检查只覆盖构建声明，Koin 运行时取值另查。 [模块清单](../../settings.gradle.kts) |
| 调度器、循环、流程算法脱离 UI | 通过 | `kernel`、`agent`、`session`、`flow` 为 JVM 模块。`KernelApi` 有提交、取消、观察、等待和队列入口。`AgentLoop` 经端口执行模型与工具，单测覆盖入队、插话、故障收口及事件。 [KernelApi](../../core/kernel/src/main/java/com/mine/mio/core/kernel/KernelApi.kt) · [五端口](../../core/agent/src/main/java/com/mine/mio/core/agent/AgentPorts.kt) · [AgentLoop](../../core/agent/src/main/java/com/mine/mio/core/agent/AgentLoop.kt) |
| 生产内核独立装配 | **违规** | App 创建 `AgentKernel`，`submit` 要求已配置 `executor`。AppFunctions、调试入口及 `SessionTurnService` 经 `KernelUiWiring.ensureWired()` 实例化 `feature:chat` 的 `ChatGenerationHost`，由宿主注册 `TurnPipelines` 和会话端口。该路径可以绕过聊天页面实例，仍带入聊天选择、显示缓存和宿主生命周期。 [内核创建](../../app/src/main/java/com/mine/mio/di/AppModules.kt#L82) · [提交前置条件](../../core/kernel/src/main/java/com/mine/mio/core/kernel/AgentKernel.kt#L72) · [执行器注册](../../feature/chat/src/main/java/com/mine/mio/feature/chat/ChatGenerationHostActions.kt#L82) |
| 定时与后台回投脱离聊天页 | **违规，P0** | `BootstrapService` 启动触发扫描和冷启动补评。`AutomationDeliverWiring`、`AgentEventWiring` 由 `ChatScreen` 的 `LaunchedEffect` 经 `ChatWiring` 首次启动。无订阅时，两个 `SharedFlow` 均无 replay，早期投递无后续消费者。交叉会话投递发出请求后直接记录 `COMPLETED`，没有等待 `runId` 或目标执行结束。内置记忆执行器和直入内核的子代理回执有自己的路径。 [引导](../../app/src/main/java/com/mine/mio/infra/BootstrapService.kt#L68) · [页面触发](../../feature/chat/src/main/java/com/mine/mio/feature/chat/ChatScreen.kt#L69) · [订阅](../../feature/chat/src/main/java/com/mine/mio/feature/chat/ChatWiring.kt) · [投递总线](../../core/automation/src/main/java/com/mine/mio/core/automation/engine/AutomationEventBus.kt#L61) · [后台总线](../../core/domain/src/main/java/com/mine/mio/core/domain/tool/AgentEventBus.kt#L21) |
| Chat UI 只调用用例 | **违规，P1** | `ChatSendCoordinator` 处理空闲与排队、执行权预留、建会话、读取链、压缩、用户消息写入及提交。核心 `SendTurnPipeline` 为程序化发送另行准备，并采用不同的写入与压缩顺序。前者还驱动乐观显示。附件保存、折叠摘要的锚点和取消期间的写入语义都应由同一逻辑用例持有。 [界面发送](../../feature/chat/src/main/java/com/mine/mio/feature/chat/ChatSendCoordinator.kt#L68) · [程序化发送](../../core/agent/src/main/java/com/mine/mio/core/agent/orchestrate/SendTurnPipeline.kt#L59) · [路由](../../core/agent/src/main/java/com/mine/mio/core/agent/orchestrate/TurnPipelines.kt#L60) |
| FLOW、结算、配置写入与显示分离 | **违规，P1** | `FlowTurnService`、`FlowNodeExecutor` 在 feature 内选图、取历史、运行节点并写业务账。`ChatTimelineWriter` 写助手回复、重生成版本并触发轮次自动化，同时管理在飞显示和 reload。UI 缓存刷新与业务完成回调串联，刷新挂起或抛错会影响后续回调。`ChatMessageOps` 中选版本、删除、编辑后重生成也含有跨调用的业务顺序。 [FLOW 执行](../../feature/chat/src/main/java/com/mine/mio/feature/chat/FlowTurnService.kt) · [节点执行](../../feature/chat/src/main/java/com/mine/mio/feature/chat/FlowNodeExecutor.kt) · [完成路径](../../feature/chat/src/main/java/com/mine/mio/feature/chat/ChatTimelineWriter.kt#L104) · [消息用例](../../feature/chat/src/main/java/com/mine/mio/feature/chat/ChatMessageOps.kt) |
| 交互能力的无头语义 | 部分通过 | 权限控制器按运行来源和委派关系决定准入，非交互来源遇到 `ASK` 有明确处理。浏览器显式返回 `needs_foreground`。`ask_user_question` 经 `QuestionBus` 等待答复，当前回答路径依赖聊天挂载。已核对的 AppFunctions 声明仅有建会话、提交、取消三个调用，没有对外结果查询和答复方法。具体外部调用可用面仍受 Android 平台条件约束。 [权限判定](../../core/tools/src/main/java/com/mine/mio/core/tools/SessionPermissionController.kt#L134) · [浏览器宿主契约](../../core/browser/src/main/java/com/mine/mio/core/browser/BrowserSession.kt#L101) · [提问等待](../../core/domain/src/main/java/com/mine/mio/core/domain/tool/QuestionBus.kt#L46) · [聊天答复](../../feature/chat/src/main/java/com/mine/mio/feature/chat/ChatScreenMounts.kt#L74) · [Android AppFunctions](https://developer.android.com/ai/appfunctions) |

项目目录名也承担了历史职责。`core:designsystem`、`core:mediaview`、`core:editor` 和部分 `core:renderengine` 属于共享呈现实现。在 Gradle 执行边界检查中按依赖和职责归类，纯 Kotlin 调度及执行模块无需依赖这些呈现库。配置页的表单校验、模型连接测试、导入与删除等外部用例以静态抽样审阅，严格两层通过与否已经由主路径反例裁定。 [依赖方向](../claude/architecture.md#22-依赖方向禁止反向--循环)

## 2. Agent 内核成熟度

成熟度采用四级工程判据。L1 是功能链路局部可用，L2 是主要机制可复用且有测试，L3 是完整产品用例可由生产无头装配运行并有故障合同，L4 要求持续的质量、成本、移动设备性能与故障回归证据。各项独立判断，严格分层为硬门。

| 维度 | 判断 | 所依据的机制与距离 |
| --- | --- | --- |
| 回合调度与模型工具循环 | **L2** | 同会话串行、跨会话并行。排队及立即插话由内核拥有，运行来源、取消、回执、目标续跑和 step 信号可追踪。工具回填后进入下一模型步，并有步数上限。进入 L3 需要生产装配、入参与最终结果都通过无头集成验证。 [AgentKernel](../../core/kernel/src/main/java/com/mine/mio/core/kernel/AgentKernel.kt) · [队列驱动测试](../../core/kernel/src/test/java/com/mine/mio/core/kernel/KernelDriverTest.kt) |
| 持久性与调度 | **L2，进程恢复到可解释状态** | `FileKernelStore` 异步写 run、inbox 和 goal。`recover()` 将在飞及待运行记录标 `INTERRUPTED`。进程级协程能承受页面切换，未实现完整 step 恢复与产生外部副作用后的确定性对账。`recover()` 异步启动和 `submit` 入口之间缺少显式就绪屏障，冷接入并发需要单测裁定。 [状态存储](../../core/kernel/src/main/java/com/mine/mio/core/kernel/FileKernelStore.kt) · [恢复路径](../../core/kernel/src/main/java/com/mine/mio/core/kernel/AgentKernel.kt#L190) · [Android 进程生命周期](https://developer.android.com/guide/components/activities/process-lifecycle) |
| 工具授权及资源边界 | **L2** | 目录发现和派发走统一策略，权限与资源检查跟随会话、运行来源以及工作区身份。自主模式的危险动作审批、非交互来源策略、资源变化核对已经具备具体实现。新增代理和流程节点时应沿用同一入口与已有授权范围。 [Harness 实现](Harness会话权限实现.md) · [ToolDispatcherImpl](../../core/tools/src/main/java/com/mine/mio/core/tools/ToolDispatcherImpl.kt) |
| 可观测与验证 | **L2** | 有回合、step、工具事件、prompt 快照和 run 投影，支持追踪、事后诊断与确定性回归。`KernelRunSignals` 的实时流是有缓冲的 `tryEmit`，消费者应以快照和持久终态对账。真实 Provider 下的任务正确率、重试稳定性与 Android 端到端延迟还缺可比结果。 [会话日志规则](../claude/architecture.md#12-coresession会话事件日志--m0) · [实时信号](../../core/kernel/src/main/java/com/mine/mio/core/kernel/KernelRunSignals.kt) |
| 产品无头运行与可维护性 | **L1–L2** | core 内部依赖方向和端口已清楚。生产装配、提交前业务、FLOW 执行与收尾分散在聊天 feature，且现有 Koin 图验证使用静态 `verify()`。从 Gradle 图无法读出全局容器的运行时装配依赖。 [装配图测试](../../app/src/test/java/com/mine/mio/di/KoinGraphVerifyTest.kt) · [聊天宿主](../../feature/chat/src/main/java/com/mine/mio/feature/chat/ChatGenerationHost.kt) |
| 智能度与性能 | **工程机制达到 L2，效果待量化** | 一次任务可利用模型、搜索、记忆、技能、工作区和子代理。有批量只读工具并行、流程节点限流、上下文压缩和向量索引实测。任务解题率、长期记忆收益和移动设备性能需要按同模型、同预算的任务对照评估。 [工具批调度](../../core/agent/src/main/java/com/mine/mio/core/agent/runtime/ToolBatch.kt) · [并行信息组](../../core/flow/src/main/java/com/mine/mio/core/flow/ParallelInfoStage.kt) · [性能技术实现](性能/性能技术实现.md) |

## 3. Core 协作能力与扩展路径

当前已有三种协作形式。Agent 循环通过工具目录在下一步消费工具观测。流程引擎执行预定义节点并传递产物。内核通过会话收件箱衔接派生运行与父任务。三者可共用模型和工具底座，运行来源、授权和结果归属继续沿现有契约传递。 [工具装配](../../app/src/main/java/com/mine/mio/di/AppModules.kt#L118) · [流程引擎](../../core/flow/src/main/java/com/mine/mio/core/flow/FlowEngine.kt) · [收件箱路由](../../core/kernel/src/main/java/com/mine/mio/core/kernel/KernelTurnRouting.kt)

| 已有协作 | 能力与具体收益 | 建议扩展与约束 |
| --- | --- | --- |
| `kernel`、`agent`、`session`、`network`、`repository` | 调度器持有 run 顺序，Agent 持有 step，网络适配 Provider 流，仓库落消息链，日志记录事件及请求快照。可统一追查模型、工具、取消和时间线结果。 | 保持单一运行入口。按 `runId/turnId/stepId/toolCallId` 关联请求、工具、写入、自动化与结果，用有界观测面支持 UI 和外部 API。模型协议变化沿 Provider 适配器接入。 |
| `agent`、`domain`、`tools`、`plugin`、MCP | `ToolCatalog` 统一发现，`ToolDispatcher` 统一执行，本地工具、插件和 MCP 可替换扩充。 | 为已有工具契约补齐调用结果的错误码、可重试性、工件引用和来源，仅在消费者需要时增加类型。并行与权限读取同一份可判定的工具能力描述，兼容现有文本结果。 [MCP Tools 规范](https://modelcontextprotocol.io/specification/2025-11-25/server/tools) |
| `knowledge`、`memory`、`domain`、`agent` | 知识库提供可引用文档证据，记忆复用会话与用户上下文。显式工具与用户选定注入规则决定是否进入请求。 | 用同一查询在检索开关、精排、记忆及其组合上做消融实验。证据保留文档和片段 ID，记忆保留来源和范围。压缩时重点保存用户条件、目标和未完成动作。 [知识库配置](知识库配置实现.md) · [上下文压缩](上下文压缩实现.md) |
| `workenv`、`skill`、`tools` | 技能给模型可复用流程，工作区提供文件与实际产物。技能本身、资源范围和动作准入已有分工。 | 优先引入具备来源、类型和作用域的工件引用。后续步骤按需读取证据，避免在 prompt 与父子回执之间重复复制长输出。 [技能实现](技能实现.md) · [工作环境实现](工作环境实现.md) |
| `flow`、`agent`、`tools` | Flow 根据验证过的有向图沿一条节点路径执行，节点内的信息任务可限并发，结果按配置顺序归并。适合并行读取独立证据，再由主节点综合。 | 用结构化的成功、部分成功、超时与产物对象连接信息阶段和主节点。共享资源的写入保序并在实际授权范围内交给负责该结果的节点。 [流程并行信息节点实现](流程并行信息节点实现.md) |
| `tools`、`agent`、`kernel` 子代理 | 派生执行与父会话分离。结算回执直接进入内核收件箱，在运行边界领取并在写入后确认，已有协作契约。 | 子任务携带目标、输入、工具范围、预算和验收条件。由父级核对结果、归并证据和处理失败。固定分工优先放流程，独立且需动态探索的工作适合子代理。 [子代理会话实现](子代理会话实现.md) |
| `automation`、`memory`、`kernel` | 时间和轮次触发可派发记忆沉淀、子代理或会话投递。自动化任务有自己的配置和运行记录。 | 投递经逻辑层直接受理并关联 automation run 与 kernel run。区分触发已受理、目标运行中、完成、失败和跳过。需要跨进程保证的触发才进入持久队列。 [自动化实现](自动化任务实现.md) |
| `browser`、`mobile`、`audio` | 这些模块把 Android 平台能力接入运行，部分能力受前台宿主、服务授权或用户介入约束。 | 由宿主适配器向运行时报告当前能力和等待状态。模型端看到明确定义的可用性与失败，UI 只承接用户需要完成的交互。 [Browser Use 实现](BrowserUse实现.md) |
| `model`、`domain`、`database`、`datastore`、`repository`、`backup` | `model/domain` 定义配置与数据契约，仓库汇聚 Room、DataStore 和服务端数据。备份跨越主库、记忆、知识及相关文件，为数据生命周期提供独立入口。 | 配置解析用一次运行的生效视图驱动模型、工具和资源，保留来源及覆盖关系。恢复前后应验证消息、工作区引用和任务记录的可解释性。 [配置解析](../../core/domain/src/main/java/com/mine/mio/core/domain/session/AgentConfigResolver.kt) · [备份职责](../claude/architecture.md) |
| `a2ui`、`renderengine`、`highlight`、`editor`、`mediaview`、`designsystem` | A2UI 解析模型流中的结构化片段。其余模块为聊天内容、编辑器、媒体预览和共享组件提供呈现能力。 | 编辑、卡片操作和媒体选择通过逻辑用例提交，运行结果以稳定的消息、工件或交互对象投影。无头装配可以记录结构化结果而无需启动呈现。 [A2UI 实现](A2UI实现.md) · [模块依赖](../../settings.gradle.kts) |

能力可见性也影响协作可靠性。当前 `enabledMcpTools` 能通过配置写入，运行面主要读取全局启用的 MCP 服务，再经发现与权限过滤。扩展工具协作前应明确哪个字段决定本轮可见性，并让 UI 的生效配置说明和运行时从同一份解析结果读取。 [配置和实际执行对照](主聊天与项目架构总览.md#5-边界不清楚的位置)

扩展模块的验收单位应是用户任务。一个可重复的样例是根据工作区中的历史记录和知识库制度生成一份有来源的核对报告。单 Agent 串行、加入两路并行只读取证、再加入独立核验三个配置可比较召回、引用正确率、产物、耗时和 token。这样能识别哪一种协作提高了有效完成率，以及提高来自检索质量、独立校验还是更高的模型预算。 [AI Agents That Matter](https://arxiv.org/abs/2407.01502)

## 4. 行业先例与论文基准

| 来源 | 研究事实或工程做法 | 对 Mio 的比较项 |
| --- | --- | --- |
| Android 架构、AppFunctions | 官方以单向数据流安排状态与事件，支持把业务能力作为系统 API 暴露。 | 对比 AppFunctions 与用户发送的落库、队列、权限决策和终态。Android 平台适配器可以依赖系统 API，执行装配需要脱离呈现模块。 [架构建议](https://developer.android.com/topic/architecture/recommendations) · [AppFunctions](https://developer.android.com/ai/appfunctions) |
| OpenAI Agents SDK | Runner 统一循环、工具、会话、委派和 tracing。 | Mio 已拥有相应的循环和端口，可沿用本地 Kotlin 实现，重点比较生产 Runner 的依赖闭包、事件关联、交互等待和结果查询。 [Runner](https://openai.github.io/openai-agents-js/openai/agents-core/classes/runner/) · [Agents SDK](https://openai.github.io/openai-agents-python/) |
| LangGraph 持久执行 | 持久化状态后可以从已有进度重新进入流程，重放契约要求把非确定性或有副作用的操作隔离，并考虑幂等。 | Mio 的中断识别与步级恢复应分别验收。可重试的读操作允许恢复，执行结论未知的写操作先对账。 [Durable execution](https://docs.langchain.com/oss/python/langgraph/durable-execution) |
| ReAct，ICLR 2023 | 交错推理和行动。原实验在 ALFWorld、WebShop 分别比所比较的模仿学习与强化学习方法高 34、10 个百分点。 | 下一步应消费工具观测并处理异常。Mio 有这条反馈链，实际效果由本项目任务集上的最终状态与轨迹验证。 [ReAct](https://arxiv.org/abs/2210.03629) |
| τ-bench | 比较最终数据库状态与目标。原论文报告当时测试的先进函数调用 Agent 总体成功率低于 50%，零售域 `pass^8` 低于 25%。 | 任务要检查真实副作用与策略合规。`pass^k` 关注同任务连续稳定成功的概率，同时报告一次运行成功率。 [τ-bench](https://arxiv.org/abs/2406.12045) |
| AndroidWorld | 20 个 Android App 和 116 个可编程任务，原论文最佳基线 30.6%。任务参数变化会显著影响表现。 | 对比系统结果和素材变化下的稳定性。Mio 的设备交互由用户执行验收，可用日志及可读目标状态核对结果。 [AndroidWorld](https://arxiv.org/abs/2405.14573) |
| MAST 与 Anthropic 多代理研究 | MAST 分析 7 个框架、1600 多条标注轨迹，归纳 14 种失败模式。Anthropic 报告其内部广度研究任务上，一组主代理加子代理比单代理高 90.2%，并指出多代理的 token 成本上升。 | 预定义交接、清楚的停止条件和外部结果核验比增加代理数量更值得优先验证。并行方案按同任务、同预算和选择性失败对照。 [MAST](https://arxiv.org/abs/2503.13657) · [Anthropic 多代理研究系统](https://www.anthropic.com/research/multi-agent-research-system) |
| Lost in the Middle、BERGEN | 长上下文实验发现相关信息位置影响利用率。BERGEN 提供统一的检索增强评测框架。 | 知识库看 Recall@k、nDCG@k，生成看引用正确率和答案所需证据覆盖。长历史在不同证据位置和压缩策略下重复执行。 [Lost in the Middle](https://arxiv.org/abs/2307.03172) · [BERGEN](https://aclanthology.org/2024.findings-emnlp.449/) |

## 5. Android 稳定性与性能

- **进程存活与任务恢复。** 当前任务在进程级协程中推进。系统回收后，已写入状态能标记中断。定时扫描依赖应用进程运行，冷启动会补评部分任务。对于有持久触发要求的用例，可由 Android WorkManager 承接唯一任务、调度恢复和退避，内核继续负责业务检查点和执行权。需要用户可见且持续的工作应按 Android 的前台服务限制选型。时间精度是独立契约，后台调度应以系统可保证的语义向用户呈现。 [定时引擎](../../core/automation/src/main/java/com/mine/mio/core/automation/trigger/TimeTriggerEngine.kt) · [WorkManager](https://developer.android.com/develop/background-work/background-tasks/persistent) · [前台服务启动限制](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start)
- **主线程与工作量。** 生产内核和聊天宿主使用 `Main.immediate`，源码明确关联聊天缓存的主线程约束。网络挂起和异步 IO 已分担部分工作，prompt 构建、历史整形、流事件和投影的 CPU 时间仍需测量。拆出独立执行装配后，按 CPU、IO 和 UI 投影的实际职责配置调度器，再用 trace 验证。 [生产内核作用域](../../app/src/main/java/com/mine/mio/di/AppModules.kt#L82) · [Android Benchmark](https://developer.android.com/topic/performance/benchmarking/benchmarking-overview)
- **并发与存储。** 同会话串行降低时间线竞争，只读批默认并行 3，写或未知动作批保序。FLOW 有节点内并发上限和超时。生产容量应按模型服务限流、每次运行工具 fan-out 及同资源冲突测量。当前 run 存储使用 `Channel.UNLIMITED` 异步排队，建议用慢盘故障实验测积压和内存，并验证关键控制记录的提交确认。高频显示数据可按需要合并。 [工具批调度](../../core/agent/src/main/java/com/mine/mio/core/agent/runtime/ToolBatch.kt#L42) · [持久化队列](../../core/kernel/src/main/java/com/mine/mio/core/kernel/FileKernelStore.kt#L48)
- **已有数字的边界。** 仓库桌面对拍在 5 万向量上测得候选查询与本地重排 P95 从 445.77 ms 降至 106.90 ms，平均 Recall@80 为 97.50%，最低 77.50%，ANN 文件约 104.73 MiB。该数字排除嵌入、远端精排和真机开销。Android 侧已有 Baseline Profile 机制及启动基准源码。端到端时间、内存和帧数据仍需采集评定。 [知识库对拍](性能/性能技术实现.md#桌面基准) · [启动基准源码](../../app/baselineprofile/src/main/java/com/mine/mio/baselineprofile/StartupBenchmarks.kt) · [Baseline Profiles](https://developer.android.com/topic/performance/baselineprofiles/overview)

## 6. 修复顺序与验收

```mermaid
flowchart LR
    subgraph UI[UI 层]
        Chat[聊天与设置]
    end
    subgraph Runtime[逻辑处理层]
        Entry[用例与运行接口]
        Kernel[AgentKernel 与执行管线]
        Ports[模型与工具端口]
        Store[会话和运行存储]
        Trigger[AppFunctions 与后台触发适配器]
        Entry --> Kernel
        Kernel --> Ports
        Kernel --> Store
        Trigger --> Entry
    end
    Chat -->|提交意图| Entry
    Entry -->|状态与结果| Chat
```

| 优先级 | 建议落点 | 可执行的通过条件 |
| --- | --- | --- |
| **P0 生产无头装配和投递** | 由独立于 feature 的生产装配创建可直接提交的内核。先完成恢复和必要端口准备，再启动时间及后台事件生产者。交叉会话投递通过可确认受理的逻辑端口，按关联的 `runId` 落终态；涉及跨进程承诺的任务使用持久队列和去重键。 | 无 `feature:*` 的生产装配依赖闭包测试。只启动逻辑层，用脚本模型与真实测试仓库覆盖外部提交、定时投递和后台回报。每条有效输入产生可查 run，重复触发时同一幂等键只受理一次，失败有明确终态。 |
| **P1 聊天命令与结算收口** | 沿用 `KernelApi`、`TurnPipelines` 和仓库接口，将发送准备、FLOW 执行、助手结果持久化、消息编辑与重生成顺序移入逻辑层。UI 传入用户输入、会话和操作意图，保有草稿与乐观显示。由业务提交触发轮次自动化，UI 重载订阅持久结果。 | 同一输入经 UI 调用口和外部口，在相同来源条件下产生相同事务结果。覆盖新会话、取消压缩、附件、立即插话、排队和重生成。用源码依赖门和无头合同测试同时守住边界。 |
| **P1 明确恢复与人工交互** | 沿现有 run 契约提供查询、取消、人工等待和终态。先处理受理及结果的持久性和幂等，再选需恢复的步骤。浏览器等前台工具保留明确平台状态。 | 用失败注入在受理后、模型中途、工具副作用后、消息写入后及终态记录前分别中断。验证重启后的状态、目标资源与工件数量。交互用例等待明确答复，平台能力不可用时返回相应状态。 |
| **P2 性能及协作收益** | 固定 Provider、模型、提示词版本、工具集合、测试数据和预算，跑单代理与并行/多代理对照。移动端先对热路径做 trace，再按数据调整缓存、调度器及并发。 | 每任务记录最终状态、`pass^1`、`pass^k`、引用质量、模型/工具调用数、token 成本、排队时间、TTFT、总耗时 P50/P95、峰值内存和帧时间。同步给出样本规模、设备、网络条件和失败分类。以单位成功成本和 P95 选择协作策略。 |

无头合同至少覆盖以下场景。普通发送和 FLOW 跑到已写入的最终回复。子代理回执能在父运行边界被领取一次。定时交叉会话投递收到真实 `runId` 并正确呈现目标失败。工具审批遵循运行来源和现有授权，人工回答有明确接口和可见状态。后台中断后，恢复模式、收件箱、已提交工件与 UI 重订阅看到的终态一致。

真机 UI 验收由用户操作。可在聊天提交一个耗时任务后切换会话，再返回核对任务标识及唯一回复。在后台中心核对触发记录和目标会话结果。用含附件、压缩或重生成的一轮核对附件、消息和版本的顺序。发现异常时记录时间、入口、任务 ID 及期望终态，机器侧按同一标识采集日志。AndroidWorld 和 Macrobenchmark 的自动点击脚本不参与本轮验收。

## 7. 本次验证记录

- `:app:compileDebugKotlin` 和 `lineGate` 硬门通过。行数门报 13 个 Screen 文件超过 200 行软上限。17 个模块的测试报告共 2,322 项，2,316 通过，6 项因 Windows 宿主符号链接条件跳过，0 项失败。`ToolGateEndToEndTest` 验证内核与工具闸，`KernelDriverTest` 验证排队与续跑，`KernelRecoveryTest` 验证中断识别。生产冷启动装配仍需独立集成测试。 [工具闸测试](../../core/kernel/src/test/java/com/mine/mio/core/kernel/ToolGateEndToEndTest.kt) · [中断恢复测试](../../core/kernel/src/test/java/com/mine/mio/core/kernel/KernelRecoveryTest.kt)
- JVM 投递实验直接使用编译后的 `AutomationDeliverBus` 和 `AgentEventBus`。先发射再订阅，250 ms 内未收到。注册订阅时发射，两个总线均成功收到同一对象。结合唯一生产订阅启动点，这解释了冷启动窗口。实验覆盖总线行为，Android 整条定时链路仍由无头集成测试封板。 [SharedFlow 无订阅者语义](https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-core/kotlinx.coroutines.flow/-shared-flow/)
- 论文数字来自各自实验。Mio 的真实模型任务成功率、真机时延、耗电和交互表现留待当期采样。评估期间使用源码、编译和本地测试，不涉及装机或 Android 界面操作。

本地复查命令兼顾 Android 本地单测和纯 JVM 测试。在 PowerShell 中运行。

```powershell
.\gradlew.bat --offline --continue :app:compileDebugKotlin :app:testDebugUnitTest `
  :core:agent:test :core:kernel:test :core:session:test :core:flow:test :core:domain:test `
  :core:automation:testDebugUnitTest :core:tools:testDebugUnitTest :core:knowledge:testDebugUnitTest `
  :core:workenv:testDebugUnitTest :core:memory:testDebugUnitTest :core:network:testDebugUnitTest `
  :core:repository:testDebugUnitTest :core:plugin:test :core:skill:test `
  :feature:chat:testDebugUnitTest :feature:flow:testDebugUnitTest lineGate --console=plain
```
