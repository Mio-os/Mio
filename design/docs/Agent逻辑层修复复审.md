# Agent 逻辑层修复复审

> 截至 2026-11-25；审核基线 `ce8bbc1a65f57fa51bd5abedb8bf4f36cd091180`。
> 对照 [首轮审计](Agent逻辑层协作审计.md)，审查 Batch 1–6 的实际调用链、原故障复现和邻接分支。生产源码未修改。

## 1. 结论

**原报告的直接触发场景已修复，但仍确认 9 组遗漏或回归，不能判定逻辑层全部清零。** 本轮建议 P1 4 组、P2 5 组；均有新增的正确行为断言失败证据，共 10 个失败用例。目标续跑一组包含 FLOW、助手重生成两例。

记忆仓库的永久内容拒写已移除，新播种预设也不再“一律不记”。本轮继续按集中围栏、已授范围内连续执行评审；没有将全局可达、共享资源或跨会话能力本身列为问题。

| ID | 优先级 | 尚存问题 | 与修复的关系 |
| --- | --- | --- | --- |
| V1 | P1 | FLOW、助手重生成设置目标后仍不自动续跑 | 原 K1 相邻入口遗漏 |
| V2 | P1 | 定时扫描中途取消，任务占位未释放，后续扫描永久跳过 | Batch 3 引入 |
| V3 | P1 | 普通工具收到响应头后，取消不能打断正文读取 | Batch 5 的取消修复未覆盖完整消费期 |
| V4 | P1 | 工具完成后中断，下一轮预算仍漏算工具结果 | 原 R2 中断分支遗漏 |
| V5 | P2 | MCP 旧发现请求晚到，覆盖新配置缓存并调用旧端点 | 原 T4 并发分支未收口 |
| V6 | P2 | Comfy 本地状态查询被远端网络请求持锁阻塞 | Batch 6 引入 |
| V7 | P2 | 生图进程缓存重新解析已删除的作品引用 | Batch 5 引入 |
| V8 | P2 | 单文件技能能读能删，但插件编辑仍失败 | 原 R4 写入链未接通 |
| V9 | P2 | 参数尚未开始生成就触发 length，仍发出空对象调用 | 原 A2 截断边界遗漏 |

## 2. 实际测试结果

- **广域基线：2668 项，2662 通过、0 失败、6 跳过**；覆盖原有 25 个 core 模块、app 的 DI/媒体入口，以及聊天的四组非 UI 逻辑测试。旧记忆文案断言和 Comfy 文件替换测试本轮都通过。
- **原专项：24 个生产实现用例全部通过。** 原 25 项中的 QQ 状态算法模拟用例把旧算法硬编码在测试假件中，首次原样复跑仍失败，但它不再代表当前实现。本轮移除该旧算法模拟，以当前 QQ main.js 的实际 Node 执行替代：新拆分状态、旧状态兼容两种交错均通过。首轮证据仍保留于原 results.json/Git。
- **扩展专项：36 个 JVM 用例，26 通过、10 失败、0 跳过；另 2 个当前 QQ 源码用例通过。** 26 个 JVM 通过项包括原 24 项和 FREE 目标续跑、正常空对象调用两个正向对照；10 项失败归为上表 9 组。
- app 编译、lineGate 硬门、agentBoundaryGate 通过；9 个既有 Screen 软上限提示未混为硬门通过。
- 失败均位于目标行为断言，没有编译失败、初始化异常或跳过混算。
- [逐例证据与逐模块计数](../testcases/agent-logic-audit/reaudit-20261125.json) · [复跑入口](../testcases/agent-logic-audit/README.md)。

这不是设备全链路验收：未操作/检查 UI，未调用真实无障碍、Shizuku、V8 进程或外部付费服务。HTTP 使用本机服务；部分仓库/模型/平台端口使用假件。6 项 workenv 符号链接测试因 Windows 条件跳过。本轮未重跑 Android Lint，未将上轮 Lint 结果冒充本轮执行结果。

## 3. 原 21 组逐项核对

“已修”限定原报告列明的触发场景；关联 V 项为本轮另验出的未闭合路径。

| 原项 | 当前源码与验证结果 |
| --- | --- |
| K1 Goal 接线 | app 完整转发三参 set/context；原真实 DI 用例通过。其他终态入口见 V1。 |
| K2 冷恢复绑定 | 编解码保存 workspaceBindingId；原文件往返与改绑过滤通过。 |
| K3 定时任务互相阻塞 | 长派发移到扫描锁外；原两会话并发用例通过。扫描取消见 V2。 |
| K4 FLOW 附件 | 首阶段主节点及并行信息任务收到结构化附件；FREE/FLOW 对照通过。 |
| T1 插件取消断链 | 桥改 suspend、取消异常透传；原挂起宿主写入取消用例通过。 |
| T2 快速回合丢来源 | runId 预留、执行前登记、失败撤销均有生产 DI 接线；原竞态用例通过。 |
| T3 QQ 状态覆盖 | seq 与 heartbeat 分键；直接执行当前 JS 的两种交错通过。 |
| T4 MCP 配置不生效 | 签名重建与写入口 invalidate 已接；顺序更新通过，并发见 V5。 |
| T5 生图不能读图 | 回执提供引用、生产注入 MediaRepository，原生成→读取通过；删除后见 V7。 |
| T6 插件助手删除 | 生产入口接统一 AssistantDeletion；原外部插件删除运行助手用例通过。 |
| R1 自动化工作区 | SESSION 基线联合读取/订阅 cwd 与 binding；原两个用例通过。 |
| R2 上轮输出漏预算 | 普通回复补算 completion；原用例通过，中断工具回执见 V4。 |
| R3 压缩丢工具事实 | 摘要输入包含工具名、参数、结果；原短回执用例通过。 |
| R4 平铺技能加载 | 读取和删除已支持 .md；原加载通过，插件编辑见 V8。 |
| R5 技能错选资源 | 名称与 canonical 根归属检查覆盖正常 API；原读/删两例通过。 |
| R6 记忆永久禁记 | 仓库内容硬拒绝已删除，新播种预设同步；合成测试号正常写入。 |
| R7 记忆改名丢数据 | 先校验，Room 生成实现确实用事务写新删旧；原失败保留用例通过。 |
| R8 后台作业未启动取消 | Job 完成回调落终态，原子标志控制一次发布；原用例通过。 |
| A1 完成回执被取消抹掉 | 每项结果即时回填；原成功写入→后续取消用例通过。 |
| A2 截断参数变空调用 | 原半截 JSON/EOF 两例被拦截；首参数字节之前截断见 V9。 |
| A3 图片错挂/重生成丢图 | 图片随消息贯穿管线；原纯图输入、助手重生成两例通过。 |

## 4. 尚存问题与证据

### V1 · P1 · FLOW 与重生成没有统一的 Goal 终态驱动

FLOW 完成分支直接返回，普通 FREE 发送之后的 afterTerminal 目标检查被跳过；FREE 重生成也在生成结束后直接返回。工具设置成功，目标仍 ACTIVE，续跑身份存在，但没有 GOAL run。

- 定位：[TurnPipelines:101](../../core/agent/src/main/java/com/mine/mio/core/agent/orchestrate/TurnPipelines.kt#L101)、同文件 132 与 178–202；[FlowTurnService:141](../../core/flow/src/main/java/com/mine/mio/core/flow/execution/FlowTurnService.kt#L141)。
- [复现](../testcases/agent-logic-audit/sources/core-runtime/GoalCompletionEntryAuditTest.kt)：真实运行时工厂/内核，dispatcher 执行与 GoalSetTool 相同的状态写入。FREE 普通发送对照通过，FLOW、助手重生成期望续跑 1 次，实际均为 0。
- 修复方向：成功回合的目标驱动归统一终态入口，覆盖 FREE/FLOW/重生成并保留来源身份，避免每个分支自行补一份判断。

### V2 · P1 · 扫描取消泄漏 inFlight，定时任务在同进程内不再派发

扫描先把任务放入 inFlight，并把派发闭包存在本地；全部扫描成功后才启动闭包。若后续任务的排期写入被系统取消，前面闭包不会启动，唯一的 finally 释放也不会运行。后续每次扫描都认为该任务仍在执行。

- 定位：[TimeTriggerEngine:61](../../core/automation/src/main/java/com/mine/mio/core/automation/trigger/TimeTriggerEngine.kt#L61)、92–101。真实取消来源包括 [AutomationWakeup:127](../../app/src/main/java/com/mine/mio/infra/AutomationWakeup.kt#L127) 的 Job 停止。
- [复现](../testcases/agent-logic-audit/sources/core-automation/ScheduledClaimCancellationAuditTest.kt)：占用首任务后让第二条排期挂起，取消扫描，再只保留首任务重扫；期望派发 1 次，实际 0。
- 修复方向：认领必须有覆盖“尚未启动”的释放路径；扫描中止时归还所有未派发认领，已派发与未派发由同一状态所有者区分。

### V3 · P1 · 普通 HTTP 工具正文阶段取消关联提前结束

executeCancellable 返回响应头时就 complete 子 Job；调用方随后才读取正文。此时取消父协程无法再执行 call.cancel，工具会继续等正文或网络超时。MCP executePost 在函数内部消费正文，不能用它的通过结果代表这个 helper。

- 定位：[CancellableHttp:14](../../core/tools/src/main/java/com/mine/mio/core/tools/util/CancellableHttp.kt#L14)、[MoegirlTools:42](../../core/tools/src/main/java/com/mine/mio/core/tools/local/MoegirlTools.kt#L42)、[HanimeTools:56](../../core/tools/src/main/java/com/mine/mio/core/tools/local/HanimeTools.kt#L56)。
- [复现](../testcases/agent-logic-audit/sources/core-tools/HttpBodyCancellationAuditTest.kt)：真实 HTTP 已读到首字节，服务端受闸控制不结束；取消后不能在 1 秒验证窗口内退出，清理阶段主动 call.cancel 才解除。源码确认关联已解除，结论不只依赖耗时阈值。
- 修复方向：取消监听覆盖响应正文完整消费期，消费/close 才结束；既保持正常慢正文可读，也保持取消能打断 socket。

### V4 · P1 · 中断回合的工具结果仍漏算下一轮预算

工具返回后、下一次模型请求之前停止时，已保存回执，但 lastUsage 仍是调用工具那次请求。预算只加该次 prompt+completion，没有加尚未被后续请求消费的工具结果；下一轮真实 prompt 却完整回放它。

- 定位：[CompressionBudget:64](../../core/domain/src/main/java/com/mine/mio/core/domain/task/CompressionBudget.kt#L64)；取消落库路径 [ChatGenerationRunner:280](../../core/agent/src/main/java/com/mine/mio/core/agent/orchestrate/ChatGenerationRunner.kt#L280)。
- [复现](../testcases/agent-logic-audit/sources/core-domain/InterruptedToolBudgetAuditTest.kt)：mapper 确认回放 1500 字结果；700 prompt + 32 completion 的中断回合得到预算 734，至少应包含约 2232。
- 修复方向：保留最后一次请求实际消费到的位置，补算其后产物；不能简单把整条助手历史重新累加，避免多轮工具重复计量。

### V5 · P2 · 在途 MCP 旧发现覆盖新配置缓存

旧 tools/list 尚未完成时更新配置并 invalidate，再让新配置发现完成；旧请求晚到仍无条件写缓存。cachedTools/currentTools/resolveTool 不重新比对配置，后续调用重新落到旧端点。

- 定位：[McpToolRegistryImpl:73](../../core/tools/src/main/java/com/mine/mio/core/tools/mcp/McpToolRegistryImpl.kt#L73)、137–140；[ToolCatalogImpl:27](../../core/tools/src/main/java/com/mine/mio/core/tools/ToolCatalogImpl.kt#L27)。
- [复现](../testcases/agent-logic-audit/sources/core-tools/McpInvalidationRaceAuditTest.kt)：真实客户端、本机 old/new 端点、受控响应顺序；从 live cache 调用期望 new，实际 old。
- 修复方向：失效与缓存提交共用连接代次；在途结果只有代次仍匹配才能写入，客户端替换与缓存发布一起协调。

### V6 · P2 · Comfy 文件读锁覆盖远端网络等待

Batch 6 为状态读取加锁，但 run 本来就在同一全局锁里 submit/status/download。Agent 查询已经落盘的任务状态，也必须等远端完成；Comfy 状态流发布同样受影响。

- 定位：[ComfyImageJobsImpl:29](../../core/repository/src/main/java/com/mine/mio/core/repository/generation/ComfyImageJobsImpl.kt#L29)、69、87、102、110。
- [复现](../testcases/agent-logic-audit/sources/core-repository/ComfyImageStatusLockAuditTest.kt)：真实 ComfyClient、本机挂起 /prompt；确认磁盘已有“生成中”，本地 get 在 750ms 内取不到，放开远端后同一读取成功。
- 修复方向：快照和状态提交持短锁，网络等待在锁外；通过作业状态/版本防重复提交，保留文件替换需要的同步。未推断整个媒体列表都冻结。

### V7 · P2 · 进程产物表绕过图库删除状态

两份作品可共享同一内容文件。删除其中一份，MediaRepository 正确令该引用失效，但文件因另一份仍在而保留；read_image 在仓库返回 null 后回退进程 Map，已删除的标识再次读成功。进程重启后 Map 消失，同一引用才失效。

- 定位：[ReadImageTool:112](../../core/tools/src/main/java/com/mine/mio/core/tools/local/ReadImageTool.kt#L112)、122–126；[MediaImageOwnership:115](../../core/repository/src/main/java/com/mine/mio/core/repository/MediaImageOwnership.kt#L115)、[MediaImageLibrary:100](../../core/repository/src/main/java/com/mine/mio/core/repository/MediaImageLibrary.kt#L100)。
- [复现](../testcases/agent-logic-audit/sources/core-tools/GeneratedImageDeletionAuditTest.kt)：真实生成工具正常登记两份引用；媒体端口模拟已核实的共享文件/删除语义，删除一份后仓库拒绝该引用，真实读图仍返回成功。Robolectric 仅负责图片解码。
- 修复方向：统一由 MediaRepository 解析作品身份，去掉旁路进程表。用户仍可访问另一份有效作品；此项是删除与标识一致性，不是新增数据禁区。

### V8 · P2 · 单文件技能不能经插件更新

readText 支持 report.md，但 tree/writeText 仍只认目录。插件 writeSkill 使用 tree→create→writeText；tree 返回 null，create 又因同名 .md 拒绝创建，最终 writeText 返回“技能不存在”。

- 定位：[SkillRepositoryImpl:52](../../core/skill/src/main/java/com/mine/mio/core/skill/SkillRepositoryImpl.kt#L52)、76、114；[PluginWorkspaceApiImpl:159](../../core/runtime/src/main/java/com/mine/mio/core/runtime/PluginWorkspaceApiImpl.kt#L159)。
- [复现](../testcases/agent-logic-audit/sources/core-skill/FlatSkillEditAuditTest.kt)：真实技能仓库、与插件相同的公开调用序列；列表/读取正常，写入失败。
- 修复方向：平铺文件和目录技能的读写共享同一个资源定位契约；有文件不等于需要再建目录。

### V9 · P2 · 参数首字节前截断仍会发出空对象调用

finish_reason=length 被归为语义完成；此时若只收到工具名、尚未收到参数，rawArgs.isBlank 分支仍补 {}，发出 ToolCalls+Done。修复拦住半截 JSON，但没有覆盖这个更早的截断点。

- 定位：[ChatStreamRepositoryImpl:243](../../core/network/src/main/java/com/mine/mio/core/network/chat/ChatStreamRepositoryImpl.kt#L243)、251、261；[OpenAiStreamFormat:160](../../core/network/src/main/java/com/mine/mio/core/network/chat/OpenAiStreamFormat.kt#L160)。
- [复现](../testcases/agent-logic-audit/sources/core-network/EmptyToolArgumentsLimitAuditTest.kt)：本机 SSE 的 length+空参数仍产生可执行调用事件；正常 tool_calls 结束且明确提供 {} 的正向对照通过。未声称 shell 已成功产生副作用。
- 修复方向：区分正常结束与输出截断，区分明确空对象与尚未收到参数，不让无效调用进入工具执行队列。

## 5. 尚未列为实测缺陷的事项

- **插件工具删除自身助手**：停机先取消发起 run，沙箱收尾又取消删除 RPC，删除用例可能到不了实际删库阶段。源码链已交叉核对，但本轮未复现真实 V8 时序，未计入 9 组；不能称为永久死锁。
- **旧安装的记忆预设文本**：预设是可编辑内容，Bootstrap 既有策略只首次播种、不覆盖正文。旧文本可能保留，属于升级提示一致性注意项；不要求静默覆盖用户自定义预设，也不将它误报为仓库硬拒写残留。
- **长工具结果的摘要裁剪**：目前保留前 1200 字，末尾引用可能被裁掉；本轮确认原短回执缺陷已修，没有把有界裁剪本身另算一项故障。
- 没有把跨会话 Job、共享浏览器数据等既定开放能力重新定义为越权。未实测的设备行为仍由用户执行 UI 验收。

本轮交付为源码复审、可复跑用例、证据与台账同步，没有实施上述生产修复。全局 #122 按本报告更新当前状态。
