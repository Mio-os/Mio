# Agent 逻辑层修复复审

> 截至 2026-11-25，复审确认的 9 组问题均已修复并通过专项与广域逻辑回归。修复起点为 `485518725`。
> 修复前证据保留在 [reaudit-20261125.json](../testcases/agent-logic-audit/reaudit-20261125.json)，首轮 21 组问题见 [原审计](Agent逻辑层协作审计.md)。

## 1. 当前结果

- 专项：**43 个 JVM 用例全部通过，另 2 个 QQ 当前源码用例通过**。
- 广域逻辑回归：**2704 项，2698 通过、0 失败、6 跳过**。包含 25 个 core 模块、app 的 DI/媒体入口及 chat 四组非 UI 逻辑测试。
- `:app:compileDebugKotlin`、`lineGate` 硬门、`agentBoundaryGate` 通过。9 个既有 Screen 软上限提示保留。
- [逐项证据与模块计数](../testcases/agent-logic-audit/repair-20261125.json) · [复跑入口](../testcases/agent-logic-audit/README.md)。

## 2. 九项修复与复测

| ID | 已修逻辑 | 模块协作 | 验证入口 |
| --- | --- | --- | --- |
| V1 | Goal 成功终态统一 | FREE / FLOW / 重生成共用一次成功终态检查，保留原续跑身份；失败和取消不续跑。 | `GoalCompletionEntryAuditTest` |
| V2 | 定时认领与派发同属一个任务 | 扫描只计算到期项，独立派发协程拥有认领、排期推进与执行，完成出口释放占位。 | `ScheduledClaimCancellationAuditTest` |
| V3 | HTTP 取消覆盖完整正文 | 响应正文持有取消关联至 EOF、关闭或 IO 错误；取消打断同一个 Call，正常慢正文继续读取。 | `HttpBodyCancellationAuditTest / CancellableHttpTest` |
| V4 | 预算按真实覆盖位置计量 | 有效 usage 对应回复覆盖位置以 JSON 元数据落库，只补未消费增量；完整工具参数和 ID 先入账，同名并发按 ID 回填。 | `InterruptedToolBudgetAuditTest / ReplyBudgetRuntimeTest / ReplyBudgetRoundTripTest` |
| V5 | MCP 连接代次统一 | 客户端、工具缓存和诊断属于同一代次；旧发现晚到不得覆盖新代，已接纳调用沿原端点完成。 | `McpInvalidationRaceAuditTest / McpRegistryGenerationTest` |
| V6 | Comfy 状态查询使用文件短锁 | 查询不等待网络，文件读写仍互斥；恢复按维护锁→文件锁加锁，执行前重读状态防止旧快照重复处理。 | `ComfyImageStatusLockAuditTest / ComfyImageStatusConcurrencyTest / ComfyImageRecoveryTest` |
| V7 | 图片引用统一经媒体仓库解析 | 移除生成图片的进程旁路缓存；删除引用后读取失败，共享原件的其他有效作品仍可读取。 | `GeneratedImageReadAuditTest / GeneratedImageDeletionAuditTest` |
| V8 | 平铺技能接通编辑链 | 目录和单文件共用资源定位；单文件呈现为 SKILL.md，插件读写落到原文件，保持目录兼容及根归属围栏。 | `FlatSkillEditAuditTest / SkillRepositoryImplTest` |
| V9 | 协议完成状态决定工具执行 | 四种协议区分成功和未完成，截断、限额或错误不执行累积工具；正常无参调用和尾部用量保留。 | `EmptyToolArgumentsLimitAuditTest / ChatStreamTerminalToolTest / StreamEndSentinelTest` |

## 3. 连接处验证

目标续跑通过真实 runtime factory、内核和 Goal 状态验证普通发送、FLOW、重生成、预算只消费一次、失败/停止和外部来源上下文。定时派发验证扫描取消可重试、已交接工作不随唤醒调用者取消、在途去重及不同会话并行。

预算验证工具结果尚未消费、后续模型已消费、多轮工具、下一轮流中取消、Done 后取消和缺 usage。并行同名工具中一项成功、另一项带大参数被取消时，成功结果仍计入预算，结果按调用 ID 归属。真实消息仓库验证追加、重生成、编辑、读取和旧记录兼容；预算元数据不进入正文、搜索或类型统计，不变更数据库 schema。

HTTP 使用本机受控连接验证慢正文、取消、正常关闭、EOF 与真实 TCP 截断。MCP 验证同代并发发现共用、旧代成功/失败诊断不能污染新代、旧代已接纳调用继续原端点、新调用不能使用失效工具。

Comfy 验证提交、查询、下载三个网络等待阶段均可读取本地状态，双消费者只发布一次；现有取消重启恢复和应用入口测试通过。文件读写及备份恢复的锁序经过交叉源码复核。媒体生成→读取→删除和共享原件的其他有效引用贯通验证。

平铺技能覆盖插件所用的 tree→writeText→readText 链、删除与目录形态兼容，以及带 `.md` 后缀的目录不被误判为另一技能的平铺文件。网络终态使用真实 SSE→任务执行器→工具计数器验证 OpenAI、Responses、Claude、Gemini，截断时不发生工具副作用，正常无参工具仍执行。

## 4. 运行与限制

修复专项输出：`out/agent-logic-audit/20261125-012218-Repro`；广域输出：`out/agent-logic-audit/20261125-012318-Baseline`。两个模式均以退出码 0 完成，逐例和逐模块摘要已保存到可提交证据文件。

6 项跳过均为 Windows 条件下的 workenv 符号链接用例。测试使用可控协程、本机 HTTP、临时文件及非 UI Robolectric；部分模型、仓库和平台端口为假件。未操作或检查 UI，未调用真机无障碍、Shizuku、真实 V8 或外部付费服务；本任务未重跑 Android Lint。机器侧回归通过不等同于这些外部环境的实测。

旧消息没有请求覆盖位置时仍可读取，预算保守补计未获消费证据的工具结果，可能提前触发压缩；新记录使用明确覆盖锚点避免多轮重复计量。未新增永久数据禁区或重复授权确认，沿用现有三档 Harness 围栏；未清库、未装机。

并行任务完成网络终态修复并交由本任务纳入九项提交；其 kernel/plugin 变更也作为稳定协作输入参加本轮回归，其他改动按任务归属保留。首轮审计与修复前失败证据不改写为通过。
