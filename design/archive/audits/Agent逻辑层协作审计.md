# Agent 逻辑层协作审计

> 本页保留首轮审计基线；当前修复状态与遗留项见 [Agent 逻辑层修复复审](Agent逻辑层修复复审.md)。

> 截至 2026-11-24；源码基线 `000ce03e5`；审查近期历史为 11-22 至 11-24。生产实现未修改。
> 定位依据：[architecture.md](../claude/architecture.md)。Mio 是 Android Agent Harness；数据与能力按用户交付范围经围栏开放，不以数据类别设置永久禁区。

## 1. 结论

确认 **21 组逻辑缺陷，25 个故障复现**，建议优先级为 **P1 13 组、P2 8 组**。P1 表示影响执行可靠性、数据完整性、资源归属或明确产品契约；P2 表示特定模式、时序或能力链不完整。优先级是本轮审计判断。

核心问题是模块各自成立，但连接处没有保持同一份执行事实：目标续跑上下文在 DI 代理丢失；自动化和冷恢复丢工作区身份；插件删除绕过生命周期；工具已完成却未及时留下回执；压缩仍按聊天摘要处理，丢弃 Agent 执行证据。新增能力使这些旧边界进入实际执行链。

另有一项直接违背当前定位：已通过安装围栏的记忆写入，仍会在仓库按内容类别永久拒绝。修复应统一授权和资源入口，而不是缩减 Agent 可达能力或增加沿途重复确认。

## 2. 覆盖与证据

### 2.1 实际验证

- 广域验证覆盖 **25 个 core 模块**及 app 装配、feature:chat 的四组非 UI 逻辑测试。既有基线共 **2665 项：2657 通过、2 失败、6 跳过**。
- 广域运行另包含当时新增的 24 项复现，合计 2689 项；新增项均在预期行为断言失败。随后独立套件补入助手删除复现，**17 个测试类、25 项全部在对应行为断言失败**，没有编译失败、初始化失败或跳过混入此数。
- `:app:compileDebugKotlin`、`lineGate`、`agentBoundaryGate` 通过。lineGate 有 9 个既有 Screen 软上限提示；不能据此声称全仓没有技术债。
- 用例直接调用生产类，组合真实内核、运行时工厂、仓库、工具、DI 或本机 HTTP；外部模型、平台服务和部分存储端口使用可控假件。不是 25 条真实手机全链路测试。
- 未操作或检查 UI，未执行设备无障碍、Shizuku、真实 V8 隔离进程、付费模型或外部平台实调。workenv 的 6 项符号链接测试在本机条件下跳过，不能算通过。
- 精确任务、用例名和失败消息见 [测试证据](../testcases/agent-logic-audit/results.json)；运行方法见 [独立套件](../testcases/agent-logic-audit/README.md)。

### 2.2 逐模块连接覆盖

表中“基线”包括通过、失败和跳过；“新增”是最终独立套件数。没有新增缺陷不等于该模块无缺陷。

| 模块 | 基线 | 新增 | 本轮检查的 Agent 连接面 |
| --- | ---: | ---: | --- |
| core:model | 67 | 0 | 会话、配置层、输入 parts、工具回执、运行身份 |
| core:domain | 765 | 4 | 配置解析、提示词组装、任务循环、压缩预算与摘要、资源端口 |
| core:session | 18 | 0 | JSONL 写入队列、序号、索引、删除与 prompt 快照 |
| core:agent | 101 | 1 | 模型—工具循环、串并行工具、取消收尾、用户输入与回执投影 |
| core:kernel | 133 | 1 | 会话状态机、排队/停止/恢复、Goal、持久化收件箱、运行终态 |
| core:runtime | 46 | 4 | 发送/重生成、插件来源与回传、删除用例、自动化、FREE/FLOW |
| core:flow | 27 | 0 | DAG、首节点输入、并行节点、取消、最终回复与用量汇总 |
| core:database | 20 | 0 | 配置与会话分列、助手删除级联、仓库正常写入口 |
| core:datastore | 8 | 0 | 工具设置、偏好来源、配置消费者 |
| core:network | 410 | 2 | 三类流协议、结束判定、工具参数、视觉回填、媒体传输 |
| core:tools | 281 | 2 | 工具发现/分发、MCP 缓存、生图与读图、子代理与 Job 入口 |
| core:plugin | 53 | 1 | manifest 围栏、白名单桥、RPC 生命周期、宿主异步调用 |
| core:browser | 60 | 0 | 全局浏览器契约、互斥、手动接管、导航/快照、工具回执 |
| core:knowledge | 32 | 0 | 显式检索、索引/解析/删除、混合召回和候选存储 |
| core:workenv | 191 | 1 | 工作区根/目录/绑定、文件与 shell、后台作业终态 |
| core:audio | 22 | 0 | 语音输入输出与配置、取消和服务端口的既有测试 |
| core:memory | 64 | 2 | 所有者继承、文件变更、版本/事务、记忆预设与内容拒写 |
| core:skill | 29 | 3 | 列表/加载、frontmatter、名称定位、插件技能 CRUD |
| core:mobile | 7 | 0 | 工具聚合、能力可用性、设备宿主端口；不含真实设备操作 |
| core:automation | 32 | 1 | 定时/轮次触发、recipe、认领、派发、配置继承和结果回投 |
| core:repository | 193 | 2 | 会话/助手/自动化配置读写、Fork、级联删除调用方 |
| core:backup | 26 | 0 | 快照、恢复状态机、维护门、路径与归档校验 |
| core:comfy | 8 | 0 | 工作流输入/提交/结果、媒体发布端口 |
| core:a2ui | 25 | 0 | 模型结构化输出、解析与消费数据契约；不含 UI |
| core:websandbox | 14 | 0 | 桥分发、MCP Apps 工具/资源入口和插件权限桥复用 |
| app | 8 | 1 | Koin 生产接线、Goal、媒体入口、自动化唤醒 |
| feature:chat | 25 | 0 | ChatSendLifecycle、FlowExecutionProjection、SessionConfigRoute、VoiceInputConfig |
| **合计** | **2665** | **25** | 基线与专项复现分开统计 |

### 2.3 近期改动的关联

核对的关键提交包括：`c7fc1f987` 会话状态机与统一收件箱、`a901984c4` 发送/重生成预约、`870d73094` 最终回复与运行终态、`fd3556cd5` 统一异步作业、`26bcab637` V8、`ec5e1f398` 插件资源 API、`5d52a1088` 记忆预设、`bbc1e9336` 技能元数据，以及 `b60cc860d` 工具错误回传、`ebc912299` 视觉回填合并、`d6aab1cef` 并行工具图像顺序修复。

已修复的 held-session、工具错误不回模型、连续 user 视觉协议问题未重复登记。本轮没有对每项执行历史二分，**这些提交是上下文，不是“全部由最近三天引入”的归因证据**。

## 3. 已确认缺陷

每项“测试”链接指向正确行为断言；当前源码失败是缺陷证据，未将错误现状改成期望，也未 Disabled。

### K1 · P1 · goal_set 成功，但生产接线不能自动续跑

普通任务调用 goal_set 后目标为 ACTIVE，当前轮完成却不继续。生产 GoalAccess 代理仅实现旧二参 set，三参调用经默认方法退回旧入口，清掉续跑上下文；GoalContinuation 读到 null 返回。之后真实用户新发消息可以重新绑定，因此不是目标永久不可恢复。

- 源码：[AgentRuntimeModule:79](../../app/src/main/java/com/mine/mio/di/AgentRuntimeModule.kt#L79) → [GoalAccess:13](../../core/domain/src/main/java/com/mine/mio/core/domain/tool/GoalAccess.kt#L13) → [KernelGoalStore:54](../../core/kernel/src/main/java/com/mine/mio/core/kernel/KernelGoalStore.kt#L54)。
- [测试](../testcases/agent-logic-audit/sources/app/GoalAuthorityWiringReproTest.kt)：真实 Koin 模块与 Goal 工具；期望续跑 1 次，实际 0 次。
- 修复方向：完整转发上下文契约，以生产装配测试兜住接口演进；不凭来源字符串补造授权。

### K2 · P2 · 冷恢复丢失工作区绑定，旧作业结果进入新工作区

会话停止时旧工作区结果排队，进程重建后改绑工作区再恢复，旧结果仍触发一次执行。内存队列有 workspaceBindingId 过滤，持久化却漏掉该字段，恢复后为 null，原有两处核验失去依据。

- 源码：[KernelStoreWire:15](../../core/kernel/src/main/java/com/mine/mio/core/kernel/KernelStoreWire.kt#L15)、[FileKernelStore:157](../../core/kernel/src/main/java/com/mine/mio/core/kernel/FileKernelStore.kt#L157)。
- [测试](../testcases/agent-logic-audit/sources/core-kernel/WorkspaceInboxRecoveryReproTest.kt)：真实文件存储往返、内核改绑；应丢弃，实际继续执行。
- 修复方向：持久化资源归属字段。它不等于进程内授权，不能为此持久化本应失效的权限。

### K3 · P1 · 一个长定时任务堵住其他会话的到期任务

TimeTriggerEngine 在 tickMutex 内顺序等待 onDeliveryDue；配置式 recipe 的生产实现一路等到 kernel.awaitRun。首个模型任务未结束时，另一会话已到期的任务也不能派发，后续 tick 同样排队。

- 源码：[TimeTriggerEngine:58](../../core/automation/src/main/java/com/mine/mio/core/automation/trigger/TimeTriggerEngine.kt#L58) → [ConfiguredAutomationDispatch:121](../../core/automation/src/main/java/com/mine/mio/core/automation/engine/ConfiguredAutomationDispatch.kt#L121) → [RuntimeAutomationTurns:43](../../core/runtime/src/main/java/com/mine/mio/core/runtime/RuntimeAutomationTurns.kt#L43)。
- [测试](../testcases/agent-logic-audit/sources/core-automation/ScheduledDeliveryBlockingReproTest.kt)：两个到期 recipe，首个挂起；实际仅派发 first。
- 修复方向：短事务认领后独立执行，扫描不等待模型终局。系统唤醒 45/60 秒超时还存在“派发记录取消、内核继续”的源码风险，本轮没有把该附加后果当作独立实测项。

### K4 · P2 · FLOW 首节点丢失用户附件

同样的文本加图片，FREE 请求带图，FLOW 请求不带。FlowTurnService 先只提取 Text，又从节点历史移除本次 user，后续仅用字符串重建输入。

- 源码：[FlowTurnService:67](../../core/flow/src/main/java/com/mine/mio/core/flow/execution/FlowTurnService.kt#L67)、[FlowNodeExecutor:95](../../core/flow/src/main/java/com/mine/mio/core/flow/execution/FlowNodeExecutor.kt#L95)。
- [测试](../testcases/agent-logic-audit/sources/core-runtime/FlowAttachmentDeliveryReproTest.kt)：真实运行时工厂，FREE/FLOW 对照；FLOW 图片为空。文档/视频同路径丢失仅为源码推断。
- 修复方向：原始类型化输入进入首阶段，文本宏不能代替附件载荷。

### T1 · P1 · 插件取消后，挂起的宿主写入仍可完成

V8 RPC 作用域结束会取消 RPC 协程，但同步 PluginBridge 内的 runBlocking 不继承该 Job。正在等待的宿主写入脱离取消链，稍后仍可产生副作用。

- 源码：[AndroidJsSandboxEngine:80](../../core/plugin/src/main/java/com/mine/mio/core/plugin/AndroidJsSandboxEngine.kt#L80)、[PluginHostBridges:151](../../core/plugin/src/main/java/com/mine/mio/core/plugin/PluginHostBridges.kt#L151)。
- [测试](../testcases/agent-logic-audit/sources/core-plugin/PluginBridgeCancellationAuditTest.kt)：真实桥、可挂起宿主端口；取消后解除等待，仍写入 1 次。未启动真实 Android V8 进程。
- 修复方向：异步宿主桥保留父取消关系，统一明确已完成操作与待执行操作的取消语义。

### T2 · P1 · 插件快速 Agent 回合完成时，来源尚未登记

PluginHostApiImpl 先 submit，返回后才记 run→plugin 来源。合法的快速执行可先发出终态，daemon 查不到来源；没有 messages.read 的插件连自己的完成回执也收不到。

- 源码：[PluginHostApiImpl:260](../../core/runtime/src/main/java/com/mine/mio/core/runtime/PluginHostApiImpl.kt#L260)、[PluginDaemonRunner:193](../../core/runtime/src/main/java/com/mine/mio/core/runtime/PluginDaemonRunner.kt#L193)。
- [测试](../testcases/agent-logic-audit/sources/core-runtime/PluginDaemonAuditTest.kt)：真实内核/API/daemon 与立即调度；自有回执期望 1，实际 0。
- 修复方向：来源作为提交时元数据原子登记，再允许执行；不应要求插件额外获取读取所有消息的权限。

### T3 · P2 · QQ 插件心跳旧快照覆盖新事件序号

daemon 的 poll 和 onEvent 可以并行。QQ 样例心跳先读整个状态、等待 WebSocket 发送、再整对象写回；期间事件更新 lastSeq，随后被旧快照覆盖。并行本身不是缺陷，整对象竞争写才是此项的确定问题。

- 源码：[PluginDaemonRunner:131](../../core/runtime/src/main/java/com/mine/mio/core/runtime/PluginDaemonRunner.kt#L131)、[QQ 心跳:508](../插件样例/qq_bot/main.js#L508)、[QQ 事件:411](../插件样例/qq_bot/main.js#L411)。
- [测试](../testcases/agent-logic-audit/sources/core-runtime/PluginDaemonAuditTest.kt)：按样例状态算法控制 poll-read → event-write → poll-write；期望 seq=2，实际 1。没有连接真实 QQ。
- 修复方向：原子字段更新、按 key 短临界区，或拆开独立字段；不能把 25 秒长轮询整个锁住。

### T4 · P2 · 插件保存 MCP 新地址后，Agent 仍调用旧端点

mio.mcp.upsert 只写配置仓库，未使注册表失效。注册表按 serverId 缓存工具及客户端，客户端保留旧 URL/headers；刷新工具目录也无法替换它。页面编辑入口已有 invalidate，插件入口遗漏。

- 源码：[PluginConfigAndProviderApiImpl:190](../../core/runtime/src/main/java/com/mine/mio/core/runtime/PluginConfigAndProviderApiImpl.kt#L190)、[McpToolRegistryImpl:59](../../core/tools/src/main/java/com/mine/mio/core/tools/mcp/McpToolRegistryImpl.kt#L59)。
- [测试](../testcases/agent-logic-audit/sources/core-tools/McpConfigRefreshAuditTest.kt)：真实注册表/客户端与本机旧、新 HTTP 端点；更新后实际返回 old。
- 修复方向：公共配置写用例统一失效，或按连接配置版本维护缓存，使保存结果和实际执行一致。

### T5 · P2 · 生图工件与读图能力之间没有接通

高级生图只在展示 images 返回 mio-image://，模型工具文本没有可继续引用的工件标识；即使拿到该引用，read_image 也只认文件路径，无法打开已存在的图库图片。Comfy 查询会给该引用，但同样读不了。普通 generate_image 另有 file URI，不属于同一缺口。

- 源码：[AdvancedImageGenTools:71](../../core/tools/src/main/java/com/mine/mio/core/tools/local/AdvancedImageGenTools.kt#L71)、[PartFlow:111](../../core/agent/src/main/java/com/mine/mio/core/agent/runtime/PartFlow.kt#L111)、[ReadImageTool:136](../../core/tools/src/main/java/com/mine/mio/core/tools/local/ReadImageTool.kt#L136)。
- [测试](../testcases/agent-logic-audit/sources/core-tools/GeneratedImageReadAuditTest.kt)：真实生成工具/服务发布本地 PNG，再以产物引用调用真实读图工具，实际“图片不存在”。
- 修复方向：回执提供稳定工件标识，读图复用统一 MediaRepository 解析；无需把所有展示图片自动注入模型。

### T6 · P1 · 插件删除助手后，所属 Agent 仍在运行

插件直接调用 AssistantRepository.delete，数据库级联删会话，却没有执行统一 AssistantDeletion 的停止与清理。返回删除成功后，运行中的 Agent 仍可继续工具/网络调用，并向已不存在的会话回填。

- 源码：[PluginHostApiImpl:193](../../core/runtime/src/main/java/com/mine/mio/core/runtime/PluginHostApiImpl.kt#L193)、[AssistantDeletion:24](../../core/domain/src/main/java/com/mine/mio/core/domain/assistant/AssistantDeletion.kt#L24)、[SessionLifecycle:24](../../core/runtime/src/main/java/com/mine/mio/core/runtime/SessionLifecycle.kt#L24)。
- [测试](../testcases/agent-logic-audit/sources/core-runtime/PluginAssistantDeletionAuditTest.kt)：真实 PluginHostApiImpl/AgentKernel；仓库假件模拟已确认的 FK CASCADE。助手与会话已无，执行器未取消。
- 修复方向：插件接同一删除用例，先停机再清理；保留插件管理助手能力。记忆/自动化/todo 附属清理遗漏为源码证据，未另计实测项。

### R1 · P1 · 会话自动化继承到错误的工作目录

会话的 workspaceCwd/binding 存在 SessionEntity，agent_config 写入时有意去掉这些字段；AutomationConfigBases 却只读后者。当前目录 /workspace/project-b 解析为 /workspace，binding 也变空。子自动化和配置式派发继续消费这份不完整基线。

- 源码：[AutomationConfigBases:25](../../core/repository/src/main/java/com/mine/mio/core/repository/AutomationConfigBases.kt#L25)、[AgentConfigRows:82](../../core/repository/src/main/java/com/mine/mio/core/repository/AgentConfigRows.kt#L82)。
- [测试](../testcases/agent-logic-audit/sources/core-repository/AutomationWorkspaceInheritanceAuditTest.kt)：真实会话仓库正常创建/更新，覆盖任务继承及派发基线观测，两例均回落根目录。
- 修复方向：SESSION 基线唯一读取口合成配置和会话运行字段，并订阅目录/绑定变化。

### R2 · P1 · 压缩预算漏算最后一轮输出

预算以 lastUsage.promptTokens 为锚，只补算后续消息，没有加入锚定助手消息的输出。长回复之后继续发送会明显低估下一轮上下文，推迟压缩，可能撞上下文上限。

- 源码：[CompressionBudget:59](../../core/domain/src/main/java/com/mine/mio/core/domain/task/CompressionBudget.kt#L59)。
- [测试](../testcases/agent-logic-audit/sources/core-domain/AgentCompressionContextAuditTest.kt)：700 输入、1500 输出和继续消息，得到 702，而非至少约 2200。
- 修复方向：按下一次实际回放内容计算；工具循环多次 usage 要避免重复计量。旧测试将遗漏写成期望，不能以旧测试通过否定缺陷。

### R3 · P1 · 压缩摘要看不到已执行的工具事实

renderHistory 仅取 Text/Summary，彻底排除 Tool。文件路径、结果 ID 等若只在工具回执，摘要模型只看到“准备执行”，看不到“实际完成”。正常上下文窗口改用摘要后，继续任务所需证据缺失，可能误重试。

- 源码：[ContextCompressor:175](../../core/domain/src/main/java/com/mine/mio/core/domain/task/ContextCompressor.kt#L175)。
- [测试](../testcases/agent-logic-audit/sources/core-domain/AgentCompressionContextAuditTest.kt)：真实压缩输入不含 receipt-417.csv 或 tx-417。
- 修复方向：保留必要调用状态、结果、产物和引用，大输出按预算裁剪。旧文档本来排除工具，此项是当前 Agent 契约缺口，不是偏离旧聊天实现。

### R4 · P2 · skill_list 列出的单文件技能不能加载

仓库将 report.md 宣告为可用技能，skill 工具却固定读 report/SKILL.md，仓库读接口也只认目录，能力发现和执行不一致。

- 源码：[SkillRepositoryImpl:154](../../core/skill/src/main/java/com/mine/mio/core/skill/SkillRepositoryImpl.kt#L154)、[SkillTools:129](../../core/skill/src/main/java/com/mine/mio/core/skill/tool/SkillTools.kt#L129)。
- [测试](../testcases/agent-logic-audit/sources/core-skill/SkillResourceContractAuditTest.kt)：真实列表 → 加载，列出 report 后返回无此技能。
- 修复方向：列表和加载共享资源定位，兑现现有单文件支持。

### R5 · P1 · skills 名称可选中兄弟工作区，围栏绑定错资源

技能根与未经校验的 name 直接拼路径；对 relPath 的检查已经晚于根目录选错。获批 skills.write 的插件调用 skills.delete("../workenv") 可删除兄弟工作目录，read/write 同样错选资源。

- 源码：[SkillRepositoryImpl:69](../../core/skill/src/main/java/com/mine/mio/core/skill/SkillRepositoryImpl.kt#L69)、[PluginWorkspaceApiImpl:153](../../core/runtime/src/main/java/com/mine/mio/core/runtime/PluginWorkspaceApiImpl.kt#L153)。
- [测试](../testcases/agent-logic-audit/sources/core-skill/SkillResourceContractAuditTest.kt)：临时目录中的读、删除两例，确认访问/删除了错误资源；不涉及用户工作区。
- 修复方向：资源名称解析入口一次性确定归属，所有技能操作共用。用户仍可经工作区 API 和相应围栏操作工作区，不设永久禁区。

### R6 · P1 · 记忆层仍有永久数据禁记规则

memory.write 已列为 HIGH_RISK 安装权限，桥按授权开放，宿主调用记忆仓库后仍被内容守卫无条件拒绝。仓库硬拒身份证、SSN、Luhn 卡号；预设另外把密码、明文密钥、令牌写成“一律不记”。二者均与当前定位冲突。

- 源码：[MemoryRepositoryImpl:225](../../core/memory/src/main/java/com/mine/mio/core/memory/store/MemoryRepositoryImpl.kt#L225)、[MemoryContentGuard:10](../../core/memory/src/main/java/com/mine/mio/core/memory/guard/MemoryContentGuard.kt#L10)、[MemoryPresets:83](../../core/domain/src/main/java/com/mine/mio/core/domain/prompt/preset/MemoryPresets.kt#L83)。
- [测试](../testcases/agent-logic-audit/sources/core-memory/MemoryResourceContractAuditTest.kt)：公开合成测试号 4111111111111111 被仓库拒写。完整安装授权链为源码核验，未操作安装 UI。
- 修复方向：内容类型只用于围栏风险判定；已交付范围内没有仓库永久禁写或沿途重复确认，预设与实现同步。

### R7 · P1 · 记忆改名被拒绝，却把原文件删掉

普通 updateFileFields 先删除原名，再调用 upsertContent 校验正文。改名同时提交超上限内容时返回 Rejected，但旧文件已消失，新文件也未写入。Mutex 不能提供事务回滚。

- 源码：[MemoryRepositoryImpl:131](../../core/memory/src/main/java/com/mine/mio/core/memory/store/MemoryRepositoryImpl.kt#L131)。
- [测试](../testcases/agent-logic-audit/sources/core-memory/MemoryResourceContractAuditTest.kt)：正常写旧文件，再改名提交 MAX_BYTES+1；拒绝后原文件为空。
- 修复方向：先验证目标状态，写新删旧在一个数据库事务中完成，写入异常也保持原子性。

### R8 · P2 · 后台作业启动前取消，状态永久 RUNNING

start 创建协程后立即返回，cancel 只取消 Job。若取消先于协程体执行，体内的取消 catch/终态发布永远不会运行。

- 源码：[BackgroundJobRegistry:91](../../core/workenv/src/main/java/com/mine/mio/core/workenv/linuxenv/BackgroundJobRegistry.kt#L91)。
- [测试](../testcases/agent-logic-audit/sources/core-workenv/BackgroundJobCancellationAuditTest.kt)：可控调度器精确制造启动前取消；应 CANCELLED，实际 RUNNING。
- 修复方向：终态收敛归 Job 完成路径，不依赖 body 开始；竞争下仅发布一次。

### A1 · P1 · 后续工具取消，使已成功写入的工具回执丢失

串行 ToolBatch 用 map 等整批完成，PartFlow 才逐条回填。第一项已写成功、第二项挂起后取消时，第一项结果也未返回；取消收尾把两项都保存成“此调用没有产生结果”。

- 源码：[ToolBatch:66](../../core/agent/src/main/java/com/mine/mio/core/agent/runtime/ToolBatch.kt#L66)、[PartFlow:86](../../core/agent/src/main/java/com/mine/mio/core/agent/runtime/PartFlow.kt#L86)。
- [测试](../testcases/agent-logic-audit/sources/core-agent/ToolBatchCancellationAuditTest.kt)：第一项副作用计数为 1，第二项取消，第一项保存为未完成。没有证明副作用回滚；风险是轨迹失真和可能误重试。
- 修复方向：每项完成及时发布不可丢的结果，再进入下一项；取消只终结实际未完成项。

### A2 · P1 · 截断工具参数被改成空对象，并当成功回合发出

流末尾将参数解析失败回落为 {}，只要有 pendingCalls 又把 EOF 视为可完成。网络中断或 length 截断半截 JSON 时，调用以丢失参数的形式进入执行链。

- 源码：[ChatStreamRepositoryImpl:243](../../core/network/src/main/java/com/mine/mio/core/network/chat/ChatStreamRepositoryImpl.kt#L243)。
- [测试](../testcases/agent-logic-audit/sources/core-network/TruncatedToolArgumentsAuditTest.kt)：真实本机 HTTP/SSE，EOF 与 length 两例均得到 ToolCalls(arguments={}) + Done。
- 修复方向：区分有效空对象与解析失败，未收齐调用不得执行；将明确错误反馈给模型/运行时。测试没有声称具体工具必然造成破坏。

### A3 · P2 · 纯图新输入挂到旧消息，助手重生成丢原图

新 user 仅在 inputText 非空时创建，映射器又把当前图片挂到最后一条 user。有历史时纯图片被挂到旧问题，最后一条仍是旧 assistant。助手消息重生成依赖历史，但 historyOf 未保留原 user 图片。

- 源码：[ChatPromptAssembler:94](../../core/domain/src/main/java/com/mine/mio/core/domain/prompt/pipeline/ChatPromptAssembler.kt#L94)、[ChatInputMapper:100](../../core/domain/src/main/java/com/mine/mio/core/domain/prompt/pipeline/ChatInputMapper.kt#L100)。
- [测试](../testcases/agent-logic-audit/sources/core-domain/ImageTurnAttributionAuditTest.kt)：纯图后最后角色仍为 assistant；助手重生成图片列表为空。
- 修复方向：以结构化本轮输入判断是否建立新 user，历史保留可重放多模态内容。首条纯图、当前文本加图、点击 user 重生成不能泛化为同样故障。

## 4. 基线失败、未确认项与排除项

### 基线失败

1. `MemoryConsolidationTest` 仍断言预设必须含“例外”，近期预设改写后不含该词。这是旧文案断言，未当作执行缺陷，也未为变绿修改期望。
2. `ComfyImageEntrypointsTest` 在 Windows 临时 JSON 替换处出现 AccessDeniedException。随后单例复核在执行测试前受 `core/domain/build/classes/kotlin/main/com` 无法删除阻断，没有得到新的行为结论；需区分本机文件句柄竞争与 Android 运行行为。记录见 results.json，未计入上述 21 组产品缺陷。

### 尚无完整故障证据

插件全局 configVersion 引发无关 daemon 重启、知识索引进程中断后的 INDEXING 恢复、备份跨数据库一致性及工作目录覆盖范围、websandbox 取消异常映射。这些有待定点证明，**不混入已确认数量，也不标成已通过**。

### 明确排除

全局 Job 访问、浏览器标签/Cookie 全局共享均按现行产品契约处理，不因跨会话可达就报“越权”。插件创建会话的显式模型选择在仓库正常保存路径会落实，未误报被基线覆盖。停止状态能否被某类入口恢复属于入口契约，未仅凭不同方法名判断错误。

## 5. 修复应保持的连接契约

1. **一次入口、同一身份**：Goal、插件、自动化、后台回投保留来源、资源绑定与当前授权；缺字段不能由下游猜测填充。
2. **生命周期由统一用例负责**：停止/删除/改绑经内核所有者收口，适配器不直接绕过业务用例做仓库 CRUD。
3. **执行事实先于展示投影**：每项工具结果及时记录；取消、压缩、恢复都不能把已经完成的工作改成未执行。
4. **发现和兑现使用同一资源解析**：技能目录、媒体引用、MCP 配置的声明与实际读取/执行一致。
5. **围栏集中判定**：数据内容不设永不允许的类别；资源 API 与获批范围对应，同一授权不反复拦截。

这是本轮审计交付，不包含生产修复、出包或装机。后续修复以这 25 项正确行为断言转绿为起点，并补齐相邻成功/取消/恢复路径；不能仅靠改测试期望消除失败。修复跟踪归全局台账 #122。
