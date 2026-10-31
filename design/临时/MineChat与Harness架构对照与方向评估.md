# MineChat × DeepSeek Harness：架构对照与「以 harness 为核心」方向评估

> 2026-11-01 · 调研 + 评估（**零代码改动**，只出判断与路线）。
> 回答三问：① Harness 火在哪、核心是什么；② MineChat 跟它到底差在哪；③ 要不要转向「以 harness 为核心」。
> 口径说明：用户口中的 "Hess" 本文按 **DeepSeek Harness（`dsh`）** 理解（"你本身也是个 Hess" = 本会话就跑在 dsh 上）。
> 既有对照资产（不重复造）：`design/临时/DeepSeekHarness压缩机制技术文档.md`、`design/临时/Agent技能加载机制技术文档.md`、`design/功能/Agent形态/方案.md`、`design/功能/工具异步/方案.md`。

---

## §0 结论（先给判断）

1. **Harness 的核心不是 UI、不是 prompt、甚至不是模型**——是「**一条可重放的会话日志 + 一个可替换的主循环 + 一棵运行期插件树**」。三者合起来才叫 harness；缺任何一个，剩下的只是「带工具的聊天」。
2. **MineChat 的能力面已经和 Harness 高度重合**：工具组、proot 沙盒、审批闸门、子代理会话、上下文压缩、异步五件套（bg / todo / schedule）、记忆、技能调研——按 DSH 架构文档的能力清单逐项对，缺口只剩 skills 注册表与运行期插件。
3. **但承重结构一处都没换**：真相还是 Room 消息树、循环还在 `feature:chat`、扩展还是编译期 Gradle 模块。
4. 所以「我们越来越像 Harness」是准确的，但像的是**器官**，不是**骨架**。
5. **要不要转**：要。这不是「在两个方向里选一个」，而是把已经长出来的 harness 骨架归位——「把承重墙挪正」对聊天体验同样是正收益（可重放 = 可调试、可撤销、可审计），且不必推翻现有架构。
6. 一句话：**不是把 MineChat 改成 Harness，而是承认它已经是 Harness，然后把承重墙挪到正确的位置。**

---

## §1 Harness 是什么（官方架构 + 可核事实）

### 1.1 一句话

`Model + Harness = Agent`：模型负责想，harness 负责干——读文件、跑命令、调工具、连续几小时不停。

### 1.2 五根承重（全部出自官方 `docs/architecture.zh.md`）

| # | 承重 | 内容 | 为什么关键 |
|---|---|---|---|
| 1 | **一切皆插件**（Cordis） | 模型适配器、工具注册表、会话日志、**主循环本身**都是插件；注册是副作用，插件卸载即撤销；无特权内核 | 没有「预留给你的洞」，因为**没有墙** |
| 2 | **会话日志即真相** | append-only `SessionEvent`；模型历史 `deriveMessages()` 派生，不另存；运行时不变量：**模型可见即已记录** | 回放 / fork / 恢复 / 遥测 / 持久化全部从同一条事件流派生 |
| 3 | **turn / step 主循环 + 事件扩展点** | 一个 step = 一次模型请求 + 它调用的工具；一轮 = 零或多个 step；四道 waterfall（`agent/pre-step`、`agent/request`、`llm/stream`、`tools/*`）+ 一道 serial（`agent/turn-stopping`）；inbox / goals / jobs | 所有「拦截、改写、注入」都挂事件，不改循环本体 |
| 4 | **能力 seam** | Service Definition / Provider / Consumer 三角；换一个 provider，整个执行世界跟着搬（fs + process → 远程沙箱，Bash/PTY/LSP 一起走） | 这是「换一个提供方就改变整个产品」的机制 |
| 5 | **组合与 patch** | profile → bundle → profile patch → home patch → `--patch`；按 id 替换整条 config | 产品即配置：490 行 YAML、129 个插件行，主循环也只是一行 |

### 1.3 为什么爆火（克制的归因）

- **数据**：2026-08 开源，据多家媒体报道「上线半小时破万星、首日 28k」，MIT 协议，公开预览。
- **卖点不是「更聪明」，是「可替换」**：模型、工具、存储、界面全能换；因此适配任何 provider、任何沙箱、任何前端。
- **长任务经济性**：工具调用开销压得低，Agent 才能连续跑几小时。
- **Agent 能给自己写插件**：产品页 Creator mode 实证——用聊天写一个插件、装上、当场生效并自检。
- **时机**：大家用 CC / Codex 撞到「只能挂 hook」的墙，dsh 给的是「没有墙」。

> ⚠ 辨伪：`harness.io/blog/agent-loop-new-os` 是同名 CI 公司的博客，**不是** DSH 官方文档，别拿它当架构依据。

---

## §2 MineChat 现状解剖（代码证据）

| 层 | 落点 | 现状 |
|---|---|---|
| 真相 | `core:database`（15 表） | 消息**树**：`message.is_selected` 即分支指针、摘要行插入式折叠；prompt 每次生成现拼 |
| 主循环 | `feature/chat/ChatGenerationRunner.kt`（286 行，`while(true)`） | 解析模型 → 拼 prompt → 流式累积 → 工具轮 → 轮间预算 → 收尾落库 |
| 第二循环 | `core/domain/task/agent/TaskAgentRunner.kt` | 压缩 / 记忆沉淀用的单发或有限步回环 |
| 回合抽象 | `core/domain/session/SessionTurnService.kt` | **接口在 domain、实现在 feature**（半归位）；子代理 = 隐藏普通会话，复用主 runner |
| 生成态 | `ChatGenerationHost`（进程级 single） | 单写者 + `combine` 派生，跨页面保活——结构上很像「日志 → UI 投影」，只是底不是日志 |
| 工具 | `ToolCatalog` / `ToolDispatcher` + 工具组 + `ToolApprovalGate` | 7 组在册；24K 出口帽；审批闸门（挂起点即取消点） |
| 沙盒 | `core:workenv`（proot 容器 + rootfs + 四件套） | Android 上真跑 Linux 容器，这是稀缺能力 |
| 异步 | `workenv_bg_*` / `todo_write` / `schedule_*` | 五件套 T1–T3 已落地（进程内口径） |
| 上下文 | 压缩引擎 + 工具循环预算 | 摘要行折叠（DB 无损）+ 轮间清旧 + 溢出恢复 |
| 调试 | `feature/netcapture` | 抓包看请求体——**「日志缺位」的补偿机制** |
| 治理 | Agent形态 D8 五字段（依据/锚/触发/产物/生命周期） | 与 DSH 的 scope / event 治理是同一思路的独立发明 |

**规模**：1759 个 `.kt` / 18.8 万行（core 11.6 万 / feature 6.9 万 / app 0.2 万）。

---

## §3 逐轴对照

| 轴 | DeepSeek Harness | MineChat | 性质 |
|---|---|---|---|
| 真相源 | append-only 事件日志，历史派生 | Room 消息树 + 现拼 prompt | **结构差（最根本）** |
| 可重放 | 内建不变量「模型可见即已记录」 | 不可重放：宏/世界书/正则/摘要在生成时求值，未落最终 prompt | 结构差 |
| 主循环 | `core/agent-loop` 包，本身可替换 | `feature/chat` 里的协作类 | **归位差** |
| 回合抽象 | `Agent` 接口 + inbox + goals + `agent/*` | `SessionTurnService`（接口在 domain、实现在 feature） | 半归位 |
| 扩展 | 运行期插件树 + patch | 编译期 Gradle 模块 + Koin；新工具四处同改 | 结构差（移动端合理） |
| 工具 | `ctx.tools` 作用域注册表 + 三道 waterfall | `ToolCatalog/Dispatcher` + 工具组 + 审批 | 能力等价，缺作用域与 waterfall |
| 沙盒 | `ctx.sandbox` seam，provider 可换 | proot 容器硬绑 workenv | 能力更强，接口更硬 |
| 子代理 | subagent seam（可委派给别的产品） | `agent_run` = 隐藏普通会话，复用主 runner | **接近同构** |
| 上下文工程 | compaction 记事件 + 前缀缓存写进架构契约 | 摘要行折叠 + 轮间瘦身；**无前缀稳定性契约** | 目标同、实现不同 |
| UI | web 客户端插件 + `ConversationNodeDefinition` | Compose feature 模块 + ViewModel 投影 | 结构差（合理） |
| 多 Agent | agents 注册表 / 并行 / jobs / goals | 单 Agent + 异步侧车道（T1–T4） | 正在补齐 |
| 治理 | 事件映射 + 门禁脚本 + 文档测试同源 | 五字段登记制 + lineGate + golden 对拍 | 各有成熟面 |

---

## §4 三处根本出入

### 出入一：真相源（结构差，最根本）

- DSH：日志是唯一真相，消息历史是投影；新增一项「模型可见输入」就必须新增一个事件类型。
- MineChat：树是真相，prompt 是**每次请求现算**的函数 `f(配置, 历史, 当前时间, 压缩状态)`。
- 后果：同一会话再发一次，prompt 可能不同（`{{time}}` / `{{random}}` / 世界书按当前上下文激活）⇒ 不可重放；压缩只能对消息树做手术；fork / 撤销 / 审计没有底座；`netcapture` 是补丁而非机制。
- **关键判断**：ST 的「生成时求值」不是 bug，是语义。所以不能「改成从日志派生 prompt」，只能**把求值结果记进日志**（`prompt/assembled` 事件 + 内容寻址快照）。

### 出入二：循环归属（归位差）

- 主循环住在 `feature:chat`（展示层），领域层只有预算、压缩、任务代理。
- 后果：任何 Agent 能力增强都要动展示层；`feature:chat` 成为最大模块；主循环与 `TaskAgentRunner` 两套语义迟早漂移。
- DSH 的答案：循环是包、是插件，feature 只是它的一个消费者。

### 出入三：扩展模型（结构差，但移动端合理）

- 编译期模块 vs 运行期插件树：加能力 = 发版，这是 Android 的现实（Compose 静态 UI、无 HMR、包体与启动成本）。
- 可行子集：**MCP（已有）+ skills 注册表（已调研映射）+ 声明式插件包**（prompt section / tool / renderer 的 JSON manifest）。
- 不建议：任意 JS 运行期插件 + 运行期 UI 插件（除非确定要做平台；届时 QuickJS + 受限 UI DSL 是唯一现实路径）。

---

## §5 我的判断

### 5.1 该做，但先改定义

**不是「移植 DSH」，是「内核换位」**：Agent 运行器成为核心，chat 降为它的第一界面。

三个理由：

1. 能力已基本到位，差的只是承重墙——现在归位是搬家，晚了就是重建。
2. `feature:chat` 越大越难拆，而它只会继续变大（异步、子代理、技能都往这儿挂）。
3. 移动端是 DSH 的空位：它在桌面，Claude Code 在终端，**手机这一格空着**。

**边界（不是「不该做」）**：harness-core 不改变「打开就聊」的默认体验（D7 已定）；真正的风险是「插件化」稀释掉注入层的可编辑性——**那才是我们相对主流 harness 的差异点**，不能被稀释。

### 5.2 「chat 为核心」和「harness 为核心」冲不冲突？

不冲突：**chat 是交互形态，harness 是运行内核**（浏览器 vs 内核）。用户看到的永远是聊天框；决定它能干多少事的是下面那台运行器。

唯一真冲突在数据模型：**消息树的可编辑/分支/重生成 vs append-only 日志**。
解法是标准的：**日志为真相，树为投影**——编辑、重生成、切版本、压缩都表达成事件 + 版本指针，Room 里的树退化为可重建的索引。这是设计题，不是难题。

### 5.3 差异化定位（一句话）

**手机上的常驻 Agent**：chat 是入口，工具是手，沙盒是电脑，通知/定时/后台是它的存在感。
DSH 覆盖桌面与 Web，Claude Code 覆盖终端——**随身那一格没人占**。

---

## §6 落地参考路线（P0–P4，每阶段独立可交付、可回滚）

### P0 · 影子日志（1–2 周，零行为变化）

- 定义事件表：`turn/start|end`、`step/start|end`、`user/message`、`assistant/chunk|message`、`tool/call|result`、`prompt/assembled`、`compaction/*`。
- **双写**：现有落库路径旁边追加 `jsonl + zstd`；prompt 快照走内容寻址 blob（只存 hash + 正文）。
- 验收门：同一会话 replay 出的 messages 与当次请求**逐字节一致**（先只覆盖纯文本轮）。

### P1 · 抽核（2–4 周）

- `core:agent`：`AgentLoop`（turn/step + 四个 hook 点）+ `SessionTurnService` 实现下沉；`feature:chat` 变 adapter（保留 UI 回调）。
- 验收门：UI 零回归 + ST golden 全绿 + 首字延迟不回退。

### P2 · 真相换位（3–5 周）

- 日志为真相，消息树降为投影/索引（Room 保留做查询与渲染）。
- 编辑 / 重生成 / 分支 / 压缩 → 事件 + 版本指针。
- 验收门：replay 等价 + 树可重建 + 冷启动不回归。

### P3 · 能力 seam 化（2–3 周）

- `ToolRegistry` 作用域（per-agent）+ `sandbox` provider 接口 + `compaction` provider。
- 验收门：换 provider 不动消费方（单测钉住）。

### P4 · 扩展面（按需）

- skill 注册表（映射见 `design/临时/Agent技能加载机制技术文档.md` §5）+ MCP（已有）+ 声明式插件包。
- 不做任意 JS 运行期插件。

> 建议顺序：**先 P0**。它不改任何现有行为，却一次性买到三样东西：可重放、可调试（比 netcapture 更准）、以及 P1/P2 的全部前置。

---

## §7 风险与知情项

1. **双真相漂移（最危险）**：日志与树长期并存必漂。纪律 = 单向写（日志写、树读），树必须可重建；不允许两边都能改。
2. **prompt 快照体积**：全量存会撑爆。用内容寻址 + 只存 hash + section 元数据，正文可重建。
3. **性能**：jsonl append + zstd；投影走 Room；replay 只在后台/调试做，不进口播路径。
4. **聊天用户**：默认路径必须仍是「打开就聊」，harness 能力全在开关后（D7 已定：提示词与工具面归用户）。
5. **ST 语义**：只加「记录」，不改「求值」；四件套对拍 golden 是护栏。
6. **进程生命周期**：Android 后台限制会被 harness-core 放大（现口径「不上前台服务」是知情取舍，异步件按进程内设计，诚实但要写清）。
7. **认知**：这是一次搬家，不是重写。一旦开始，禁止长期维持两套真相。

---

## §8 资料源

- 官方架构（commit `47f9438`）：`docs/architecture.zh.md` — https://github.com/deepseek-ai/deepseek-harness
- 官方产品页（Creator mode / Everything is a plugin / 公开预览）— https://www.deepseek.com/en/harness/
- 社区书《一切皆插件》（490 行 YAML / 129 插件行 / 50 万行公开样本）— https://github.com/diguike/book-deepseek-harness
- 报道口径（开源首日 28k / MIT / Model + Harness = Agent）— https://developer.aliyun.com/article/1755830
- 仓库内既有对照：`design/临时/DeepSeekHarness压缩机制技术文档.md`、`design/临时/Agent技能加载机制技术文档.md`、`design/功能/Agent形态/方案.md`、`design/功能/工具异步/方案.md`