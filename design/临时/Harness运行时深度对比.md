# DeepSeek Harness 运行时 × MineChat Agent 核心：深度对比与缺口清单

> 2026-11-01 · 调研 + 对照（**零代码改动**，只读源码 / 文档 / 包清单）。
> 对照对象 = 本机在跑的 **DeepSeek Harness 0.2.1-rc.3**（`D:\DsHerness`，desktop runtime）。
> 前作（结论已被本文取代/扩写，不重复造）：`design/临时/MineChat与Harness架构对照与方向评估.md`（§1 五根承重）、`design/临时/Harness原语缺口与插件路线分析.md`（§1 十原语）、`design/临时/DeepSeekHarness压缩机制技术文档.md`（压缩包级取证）、`design/临时/Agent技能加载机制技术文档.md`（技能）。
> 本文的增量：① 拿到 dsh **官方文档全量 91 篇**（含 tool-catalog / config-catalog / capability-seams / persistence-catalog 四份生成目录）逐节读；② 解包 `app.asar` 取**实际装机包清单 305 个**；③ 把 MineChat 的 `core:session` + `core:agent`（M0/M1 已落地）当**既有骨架**来对，不再假设它不存在。

---

## §0 结论（先给判断）

1. **不是「缺运行时」，是「运行时的三根承重柱只立了一根半」**：dsh 的骨架 = **装配**（一切皆插件）→ **接缝**（seam 三分）→ **真相**（事件溯源）。M0/M1 已经把「真相」的地基（append-only 日志）和「循环」（turn/step 状态机）打进 core，但**承重还压在 Room 消息树上**，装配与接缝则完全没动。
2. **规模差一个量级，但差得不是「功能数」**：dsh 305 个包 / 99 个 `ctx` 键（其中 35 个 seam）/ 155 个可配置包 / 68 个工具名 / **62 个会话事件（34 个命名空间；5 个 surface + 57 个 log-only）** / 24 个实时扩展点；MineChat 16 core + 19 feature / 1701 个 `.kt` 18.4 万行 / 32 个本地工具 / **8 类事件** / **4 个端口方法**。
3. **循环已经同构，事件面完全不对称**。两边都有 inbox、steer、followup、turn-stopping 重读（MineChat 的 `AgentLoop` 甚至学到了 dsh 的「收口前重读邮箱」）；但 dsh 把拦截做成 **24 个事件**（waterfall / serial / emit 三种分派），MineChat 只有 **5 个端口方法**——任何「拦一下、改一下、拒一下」都要改 `AgentPorts` 的实现，而改实现 = 改 `feature:chat`。
4. **工具重叠只有 5 个精确同名 + 6 类等价**，其余是结构性缺口：会话查询（5 件）、技能（1 件 + 注册表）、多 agent 控制面（4 件）、文件/终端（13 件）、目标/计划（4 件）、作业（3 件）、提问/交付（2 件）、MCP 资源（3 件）。我们独有的（生图 / 萌娘 / 网页抓取 / 工作区 14 件）说明**工具是产品差异点，不是内核**——dsh 的内核里一个业务工具都没有。
5. **上下文工程是「两条不同的技术路线」，不是「谁落后」**：dsh = section 提供方 + 事件化压缩 + 溢出落盘 + token 计量快照；MineChat = ST 十三步单体管线 + 摘要行折叠 + 24K 截断 + 字符估算。ST 语义是资产（可编辑注入 DSL），**不能改成 section 拼装**；但「压缩事件化」「溢出落盘」「计量快照」三件与 ST 无关，可以照搬。
6. **治理上我们反而有一处「更强但不合 dsh 纪律」**：dsh 审批**只有 `allowed-once`，刻意没有任何持久授权记忆**（唯一的「记忆」是日志里的 `approval/asked` + `approval/decided` 审计对）；我们的 `WorkEnvApprovalGate` 有内存放行集（`envId:toolName`）。前者可审计、后者更顺滑——但我们的闸门**长在工具实现里**，加一个危险工具就要各自实现审批，dsh 是**统一 `tools/pre-execute` + 单调 `guard`**。
7. **可观测是最大的「白建」**：日志已经写了两层（`core:session` 8 类事件 + prompt 内容寻址快照），但**只写不读**——`SessionLogSource` 有读口却无一行业务消费（只有单测在用），`deriveMessages()` 不存在。dsh 的日志一落地就长出五个消费面（query / projection / telemetry / title / storage）。**我们现在有日志的成本，没有日志的收益。**
8. **装配这一条不该追**（诚实边界）：dsh 的 profile → bundle → patch → HMR 是桌面 Node 的红利；Android 不能热加载 dex（商店政策也禁），Compose UI 没有运行期插件位。可追的子集只有两个：**声明式插件**（JSON manifest：prompt section / HTTP 工具 / skill / 渲染 schema）+ **容器内 MCP over stdio**（proot 已有，缺 stdio 传输与进程监督）。
9. **按 dsh 口径的差距排序 ≠ 我们的优先级**（判据与三种路线的不同 P0 见 §7.0）：按「兑现 / 解锁 / 可感」三条判据，路线 A（harness 当内核）下 **P0** = 日志可读（`deriveMessages` + 重放等价测试）、事件面四闸（`agent/pre-step` / `agent/request` / `tools/pre-execute` / `tools/post-execute`）、工具作用域（per-agent registry）；**但路线 B（产品优先）下 P0 只有 spill**（24K 截断是静默丢信息，直接伤任务成功率），日志与事件面降到 P2。dsh 那套事件溯源/投影/profile-patch **是它的路线选择，不是 harness 的通识**——跨 harness 必做的只有六件（预算/错误恢复/审批/可中止可恢复/可观测/提示词可改）。
10. 一句话：**dsh 把 harness 做成了操作系统（内核 + 驱动 + shell + 包管理 + 遥测），我们把 harness 做成了一个应用（循环 + 工具 + 沙盒 + 漂亮的聊天界面）**。差的不是某个功能，是「内核边界画在哪」。

---

## §1 取证与口径

| 维度 | DeepSeek Harness（dsh） | MineChat | 取证方式 |
|---|---|---|---|
| 版本 | 0.2.1-rc.3（desktop runtime） | HEAD（2026-11-01） | `app.asar` 解包 / 仓库 |
| 语言/宿主 | TypeScript on Node 24（Electron 壳） | Kotlin / JVM on ART | — |
| 包/模块 | 305 个直接依赖（**297 个 `@deepseek-ai/dsh-*`**） | 16 core + 19 feature 模块 | `package.json` / `settings.gradle.kts` |
| 代码规模 | 未随包提供源码（asar 内只有产物） | 1701 `.kt` / 184,408 行（app 2.6k / core 101.9k / feature 79.9k） | 实测统计 |
| 扩展面 | 99 个 `ctx` 键（seam 35 / core 58 / service 5 / bundle 1）+ 24 个实时事件 | 5 个端口方法 + 8 类事件 | `capability-seams.md` / `AgentPorts.kt` |
| 工具 | **68 个工具名** / 25 个工具包 | **32 个本地工具** + MCP（动态） | `tool-catalog.md` / `ToolCatalogImpl` |
| 真相源 | append-only `SessionEvent` 日志（v0→v4 迁移链） | Room 消息树 + `core:session` 旁路日志（M0） | `session.md` / `architecture.md` §12 |

**资料源**（全部 2026-11-01 抓取；91 篇 `.md` 语料为一次性取证，已随任务清理，不留在仓库）：
- 官方文档站 `deepseek-harness.github.io` 的 `.md` 通道（走本机代理 127.0.0.1:7897）；四份**生成目录**尤其关键：`reference_tool-catalog.md`（111 KB，逐工具 schema）、`reference_config_catalog.md`（252 KB，155 个包各一节配置声明）、`reference_capability-seams.md`（84 KB，99 个 ctx 键的 7 列表）、`reference_persistence-catalog.md`（381 KB，逐事件/记录类型）。
- 本机 `app.asar` → `dsh/package.json`（305 依赖清单）。
- 外部文章两篇（[七牛云·一切皆插件与 MCP](https://news.qiniu.com/archives/1793325329206)、[阿里云·构建与部署教程](https://developer.aliyun.com/article/1776939)）作旁证，**但不作事实依据**——两篇都有硬伤：前者把 Cordis 说成「MCP 的对位物」（官方文档明确两者不在同一层：Cordis 管装配、MCP 管能力协议）；后者把 Cordis 描述成 `ModuleLoader` + `init→onData→onTimeout→destroy` 四阶段生命周期，与官方 `fiber`/`effect`/`inject` 模型完全对不上，且 star 数（202k / 265k）互相矛盾、不可核。**本文一律以官方文档 + asar 清单为准。**

---

## §2 dsh 运行时解剖（六层）

### 2.1 装配层：Cordis 的对象模型

| 概念 | 是什么 | 为什么重要 |
|---|---|---|
| `ctx` | 服务容器 + **代理**：读 `ctx.tools` 走服务解析器，不 import 实现 | 换实现不改消费方代码 |
| 插件 | 带 `inject` + `apply(ctx)` 的函数 / `Service` 子类 | 产品每一部分（含主循环）都是插件 |
| `fiber` | 一个已加载插件实例：`uid` / `config` / `state` / `store` / `dispose()` / `restart()` / `update()` | 生命周期与热替换的单位 |
| `effect` | **可逆副作用**：`ctx.effect()` 立即执行，disposer 在 fiber 卸载时**逆序**运行；重复调用是 no-op | 「注册即副作用、卸载即撤销」的物理实现 |
| `inject` | 声明依赖；服务就绪才加载，服务消失就卸载 | 加载顺序由依赖表达，不写启动序列 |
| `isolate` / `intercept` | 子上下文按 label 隔离某个服务的解析；拦截配置沿祖先合并 | per-agent 能力集合（agent preset）靠它 |
| 事件 | 五种分派：`emit`（不 await、只观察）/ `waterfall`（收 `next()`，**不调即短路**）/ `serial`（await、按序、有返回）/ `parallel` / `bail` | 扩展点即协议；分派模式写进 `@mode` 标签 |

**组合层次（四层叠加，后应用者按行胜出）**：
`profile.dsh.profile.bundles`（有序组合包）→ `profile/cordis.patch.yml` → `$DSH_HOME/cordis.patch.yml` → `--patch` overlay。
一条 patch **按 id 定位条目并替换其整个 `config`（不是深合并）**，所以覆盖者必须重述该行所有键；`dsh --profile web --dump-config` 打出来的任何一行都能被 patch 顶掉——**包括主循环那一行**。
随发行版模板：`web` / `headless` / `sdk` / `sdk-minimal` / `acp` / `desktop`；共享第一层是 `dsh-base`（模型适配器、工具、持久化、沙箱与审批、设置、凭据、遥测）。

**HMR**：base 默认开「仅监视配置」的 `dsh-hmr`；headless/sdk/acp 关；`sdk-minimal` 不含。配置变更 = 卸载旧 fiber + 加载新 fiber，注册随 effect 自动清空。

> 判据：**这套东西的价值不是「能装插件」，而是「没有特权内核」**——连 agent loop、会话日志、工具注册表都在配置里，可以被一行 YAML 换掉。MineChat 的对应物是 `settings.gradle.kts` + Koin：换实现 = 改代码 + 发版，所以「可替换」只到「可替换类」，不到「可替换产品」。

### 2.2 内核层：六个 core 包 + 两条横切

| 包 | `ctx` 键 | 职责 | 关键不变量 |
|---|---|---|---|
| `core/session` | `ctx.sessions` | append-only `SessionEvent` 日志 + 内存 store | 唯一真源；`seq = log.length`；**模型可见即已记录** |
| `core/system-prompt` | `ctx.systemPrompt` | section / context / tools / variable 四类提供方的组装 | `order` 升序 + 同名遮蔽；`tools()` 提供 schema |
| `core/tools` | `ctx.tools` | 作用域化注册表 + 带把关的执行流水线 | schema 白名单投影；三闸 + 单调 guard |
| `core/agent` | `ctx.agents` | `Agent` 接口、活跃注册表、`agent/*` 事件 | 句柄所有权 / 取消 cause 首个胜出 |
| `core/agent-loop` | `ctx.agentLoop` | 默认驱动器（**本身是插件，可整个换掉**） | turn/step 时序与收尾 |
| `core/scope` | 无（库原语） | 让同一注册同时表达「per-agent 可见性」与「共享生命周期所有权」 | `Scoped<T>` 编译期品牌 + `ScopedLayers` 惰性层 |
| `llm/llm` | `ctx.llm` | 消息与流式词汇 + 适配器 seam | chunk 是**封闭**判别联合 |

### 2.3 一轮 / 一步（精确时间线）

- **step** = 一次模型请求 + 它请求的工具执行；**turn** = 零或多个 step，在领取首条输入前打开、在「不再欠响应」时关闭。
- 时间线（`reference_index.md` §轮次流程 + `agent-lifecycle.md`）：

```text
turn/start
  claim（next-step 全部输入 + 轮次边界上一条 next-turn 消息）
  system-prompt/assemble (waterfall) -> agent/pre-step (waterfall: reject | enter)
  step/start -> agent/request (waterfall) -> llm.prepareCall() -> 能力准入
  system/message(reconcile) -> user/message* -> request/header | request/context
  derive & freeze -> llm/stream (waterfall) -> chunk* -> agent/assistant-stream
  assistant/message（失败则 assistant/attempt）
  工具分类 executionMode -> 独占屏障/有界滚动池 -> tool/call -> tools/pre-execute
    -> tools/execute (waterfall) -> tools/post-execute -> tool/result
  step/end -> 有 pending -> 再 claim；否则 agent/turn-stopping (serial) -> 重读 inbox
turn/end
```

- **收口由数据决定**：`agent/turn-stopping` 在「无活工具调用、无新 steering」时跑；有异议的监听器调 `agent.steer(...)`，机器**重读 inbox**——有新输入就再跑一步。反向也成立：工具结果带 `concludesTurn` 只结束当前 step，**不短路**已提交的 next-step 工作。
- **重试不重跑前段**：`agent/request-error` 触发的重试在同一 step 内重新 `prepareCall` + reconcile 同一份组装，**不重复** assembly / pre-step / user 消息准入。
- **取消窗口**：`agent/request` 或 `prepareCall()` 解析期间取消 ⇒ 系统提示词与已接纳用户批次**都不提交**。

### 2.4 inbox：两个队列、四种投递、四种取消原因

| 方法 | 目标队列 | 唤醒 | 语义 |
|---|---|---|---|
| `send(m, target, wakeup)` | `next-step` / `next-turn` | 可控 | 唯一显式路由方法 |
| `steer(m)` | `next-step` | 是 | 下一**步**边界生效；空闲则起一轮 |
| `followup(m)` | `next-turn` | 是 | 成为**自己那一轮**的唯一普通消息 |
| `inject(m)` | 下一 pre-step | **否** | 模型可见上下文，等唤醒才送 |

`AgentCancelCause = user | parent | hook | disposed`；`cancel(cause, {keepInbox})` —— 首个 cause 胜出，`keepInbox` 保留未启动工作且**不记** canceled splice。
`InboxTarget` 两队列上的结构化 `append/prepend/replace/remove/splice/clear` 会记**持久** `agent/inbox/spliced`；循环取批次用「纯删除 splice」+ 逐条 `agent/inbox/claimed`（被 reject 的消息到此为止：不 discarded、也不变 user/message）。

### 2.5 真相层：日志是唯一真源

- **核心 14 类事件**（`SessionEventMap`）：`turn/start|end`、`step/start|end`、`user/message`、`developer/message`、`system/message`、`assistant/message`、`assistant/attempt`、`tool/call`、`tool/result`、`request/header`、`request/context`、`session/end-seed`。
- **全量 62 个事件 / 34 个命名空间**（`persistence-catalog.md` 实测）：除核心 14 类，其余由插件合并进来——`agent/*`、`approval/*`、`command/*`、`compaction/*`（start/summary/end/prune）、`deliverables/*`、`goal/*`、`hook/*`、`image/offload`、`job/*`、`llm/retry`、`permission/*`、`plan/*`、`sandbox/*`、`schedule/*`、`session/title`、`session/title-llm-request`、`subagent/*`、`team/*`、`todo/write`、`tool-workflow/*`、`web/*`、`workspace/*`、`working-directory/*`……**其中只有 5 个是 surface 事件**（`system/developer/user/assistant` 消息 + `tool/result`），**另外 57 个是 log-only**（占 seq、可回放、不进模型历史）。这条比例本身就是设计宣言：**日志首先是审计账本，其次才是对话历史**。
- **信封**：`{type, seq, time, data, ignorable?}`；`data` 必须**无损 JSON**（BigInt/undefined/NaN/Map/Set/Date 一律抛）；未知类型**只有** `ignorable:true` 才能跳过，否则必须拒读整份会话。
- **`deriveMessages()` 投影规则**（这就是「模型看到什么」的唯一定义）：
  - `user/message` → user 消息（注入的也按时间位置生成 user-role，带类型化 `source`）；
  - `assistant/message` → assistant 消息（内嵌**带时间戳的紧凑 stream** 作回放/usage/UI 证据，不是第二条消息；**空内容跳过**）；
  - `tool/result` → 一等 tool-role 消息；
  - `turn/*` `step/*` `assistant/attempt` `llm/retry` → 结构信息，不投影。
- **surface 操作**：只有 `system/developer/user/assistant/tool-result` 五类可带 `surfaceOp`（`append` 或 `{op:'replace',startSeq,endSeq}`）——**压缩就是一条 `replace`**，原文全部留在日志里。
- **请求头 ≠ 提示词**：`request/header` 只存调用配置 + 适配器默认值标记 + 工具 schema（`system?: never`）；提示词是派生历史里的 surface 0 号 `system/message`。所以「提示词变了」不改 header，「换模型」才改。
- **物理形态**：JSONL（默认 zstd 帧 + checksum）、原子实体化、逐批 `fsync`、撕裂尾部先截断；**v0→v4 迁移链**（每个包只负责一个 `vN→vN+1`），已发布 generation 绝不改名/替换/删除；未来版本拒绝、损坏与不支持区分成两种错误。
- **内存 store 与持久化的边界**：`ctx.sessions` **有意不实现持久化**——只有「agent 生命周期内发布的会话」才挂 writer，生命周期外发布的会话不落任何东西。

### 2.6 能力层与观察层

- **99 个 `ctx` 键**里 35 个是 seam（Service Definition / Provider / Consumer 三角齐全才算），例如：`ctx.fs`（`fs-local` / `fs-sandbox` / `fs-ssh` → `tool-fs`）、`ctx.shell`（`bash-local` / `bash-sandbox` / `pwsh-local`）、`ctx.subagents`（spawn / fork / acp / codex / claude-code / dsh-sdk）、`ctx.approval`（应答者是监听器）、`ctx.spillStore`、`ctx.workflowEngine`、`ctx.jobs`、`ctx.schedule`、`ctx.goals`、`ctx.skills`、`ctx.lsp`、`ctx.web`、`ctx.terminals`、`ctx.sandbox(+Policy)`、`ctx.permissionPresets`、`ctx.userQuestions`、`ctx.commands`、`ctx.workspaceRegistry`、`ctx.ptcRuntime`。
- **缝的判据（原文）**：「一个包可以合并承担多个角色，但**单一角色本身不是 seam**」；价值判据是「替换一个 provider 就改变整个产品」——把 fs + process 指向远程沙箱，Bash/PTY/LSP 一起搬走。
- **观察与长跑层（九个包/服务，全部从日志派生，没有一个另存真相）**：
  - `compaction`（`ctx.compaction`，seam）：三个动词 `compactIfNeeded(agent, trigger, signal)` / `compactNow(...)` / `compactRegion(start, end, ...)`；触发 `pressure`（`agent/pre-step` 里跑，先于请求推导）与 `context-overflow`（`agent/request-error` 里跑，只在 surface 真被推进时才返回重试）。阈值 `thresholdRatio 0.8` / `headroomTokens 65536` / `retainRatio 0.16`；粒度是 **surface 位置范围**，边界靠 `toolPairingBalancedBefore/After` 保工具配对（**不保整轮**）。产物 = 三条 **log-only** 事件（`compaction/start|summary|end`）+ **一条 `surfaceOp:{op:'replace'}` 的 `user/message`**；`start` 拿日志锁、`end` 释放，**崩溃表现为「有 start 无 end」的可检测遗留锁**。派生件：`tool-result-pruner`（按 Unicode 码点裁中段，8192/4096/1024）、`image-offload`（图片换占位符，`image/offload` 不带 surfaceOp）。
  - `spill`（`ctx.spillStore`，seam）：唯一操作 `saveText({owner, source, suggestedName, content}) → SpillRef{locator, bytes, retrievalHint}`；`locator` 是**不透明句柄**（本地渲染成路径，远程可以是 URI/key），消费方只按 `retrievalHint` 渲染、**不解析**。落盘 `<root>/session-<sha256(sid)>/<random>-<safeName>`，目录 0700、文件 `open(...,'wx',0o600)`（防预植入符号链接）。`spill-policy` 的 `maxInlineTokens` 超限时把结果换成**首尾保留 + 地址**；**保存失败保留原始内联**，不会把成功调用变 `isError`。
  - `token-meter`（`ctx.tokenMeter`，固定估算器 + 每会话 fold）：`TokenMeasurement{logRevision, baseline, surfaceDeltaTokens, totalTokens, surfaceTokens, nodes[]}`；`baseline.kind==='usage'` 才复用提供方 usage，否则 `estimated`；**节点级定价**（图片按路由声明的视觉 token 计价）。压缩的触发/保留/选区**全读它**。
  - `session-query`（`ctx.sessionQuery`，14 个方法）：`searchSessions`（跨会话、按最强命中分组）/ `searchEvents`（单会话）/ `listSessions` / `readSession` / `readSurface` / `traceSession`（谱系：祖先 + 递归后代森林）/ `traceEvent`（`replacedBy` / `replacementChain` / `sourceEventSeqs`）… 过滤器 `id|cwd|created-at|parent|availability` 与 `seq|time|type|surface|text`（`surface: current|shadowed|log-only`，与 `foldSurface()` 同一状态机）；`text` 是**语义文本**正则（含工具调用/结果/待办/失败，**不含** reasoning 与流分片）；查询永远按数据处理、绝不当 FTS 语法；17 个封闭错误码。
  - `session-projection`（`ctx.sessionProjections`）：每个领域注册**一个同步纯单元** `{key, stateSchema, init, apply, wire?, stateVersion}`；注册表只订阅一次 `session/event`，每个事件过每个 `apply`（**领域不持有订阅、客户端从不折叠**）；`state` 必须是 plain JSON、无关事件必须返回**同一引用**；`snapshot()` 同步返回 `{asOfSeq, values}`；持久缓存三必写点（创建 / `turn/end` / 销毁）+ 读阶梯 `cachedSnapshot → viewCheckpoint → coldSnapshot`。
  - `session-telemetry`（两半）：捕获服务把**每条**权威事件透传为 `ledger` 记录（含内嵌 stream），进程本地流帧不进；只有 `agent-error` / `shutdown` 走 `ops` 通道（刻意不带 seq）。脱敏走 `session-telemetry/record` waterfall——**只改导出副本，权威日志永不改写**，回调抛异常则 fail-closed 扣下该条。OTel 出口是 OTLP **logs**（`/v1/logs`），`maxRequestBytes ≤ 4,000,000`，**不继承**环境凭据。
  - `session-title`：`ctx.sessionTitle` 持有**后写覆盖**的标题（log-only `session/title`），provider 唯一、`automatic: 'first-prompt' | 'all-prompts'` 决定节奏；**人工重命名即钉住**（`source:'user'` 后不再自动生成，只有 `refresh()` 能解钉）；生成前先记 `session/title-llm-request`，**失败也能复现模型看到的输入**。
  - `persistence`：`ctx.sessionPersistence` 只暴露 `create/open/stat/list`（+ `flush`），**没有平行事件类型**；`SessionHandle` 是单写者，`append` 要求首事件 seq == next-seq，`flush()` 是**唯一持久屏障**，`close()` 幂等不可取消。`session/event` 同步通知、后端 write-behind 有界窗口（首事件开窗、后续不重置）、逐批 fsync；**崩溃只丢撕裂尾部，被中断的轮次原样保留**，resume 时补 `interruptedTurnClosers`（缺失工具结果 + 未闭合 step/end + 合成 `turn/end{interrupted}`）——`interrupted` 是唯一不由循环发出的终局原因。
  - `storage`（`ctx.storage`）：只是**汇合点**、自身零 IO；后端按名注册、每个后端一个介质；领域用 `defineDomain(spec)` 声明一次（name/version/layout/tables），`single` 版不符即 `version-mismatch`，`per-record` 版可逐条丢弃；写链顺序 = 先持久 → 再改内存 → 最后 `domain/changed`。已交付后端 `json` / `sqlite`，已交付域 `session_projcache`。

---

## §3 MineChat 现状解剖（M0/M1 之后）

### 3.1 骨架

```
feature:chat
  ChatGenerationRunner（适配层，164 行）
    └── AgentLoop<I>（core:agent，130 行）        ← 循环与事件
          ├── AgentInbox<I>（106 行）             ← steer / followup 两条队列
          ├── AgentPorts<I>（85 行，5 方法）      ← 全部外部世界
          │     └── ChatAgentPorts（feature:chat） ← assemble / request / executeTools / beforeNextStep / finish
          └── SessionRecorder（core:session，8 类事件 + prompt 快照）
                └── JsonlSessionLog → filesDir/session-log/<sid>.jsonl（16MB 滚动 + blobs/ 内容寻址）
```

### 3.2 已经与 dsh 同构的部分（这是 M1 的真实成绩）

| dsh 原语 | MineChat 对应 | 判定 |
|---|---|---|
| 循环是对象、可被投递 | `AgentLoop` + `AgentInbox`（`offerSteer` / `offerTurn` + StateFlow 快照 + 撤回） | **有**（且 UI 已接：输入栏插话 + 排队条） |
| steer 在步边界生效 | `inbox.drainStep()` 在每步前 / 收口前各读一次 | **有** |
| followup 收口后开下一轮 | `run()` 内 `drainTurn()` 循环 | **有** |
| turn-stopping 重读 inbox | `if (!concludesTurn) late = drainStep(); continue` | **有**（学到点子上了） |
| 三条出口都发终局事件 | `turn/end` completed / aborted / failed，中断也发 | **有** |
| 步数闸 | `maxSteps = 64` | **有**（dsh 是数据判据 + 无硬上限，形态不同） |
| 事件日志 append-only | `core:session` JSONL + 分段 + seq 不重置 | **有**（M0） |
| prompt 快照内容寻址 | `blobs/<sha256>.json[.gz]` | **有**（比 dsh 的「内嵌 stream」粗，但方向对） |
| 落库失败不得先报完成 | `ports.finish()` 先于 `turnEnd(COMPLETED)` | **有**（细节到位） |

### 3.3 形态不同的部分（不是「落后」，是「另一条路」）

| 面 | MineChat | 说明 |
|---|---|---|
| 真相 | Room 消息树（`is_selected` 分支指针 + 摘要行折叠） | 树是真相、prompt 每次现算；日志是旁路 |
| 提示词 | ST 十三步单体管线（`PromptBuilder`） | 可编辑注入 DSL 是产品差异点，**不能**改成 section 拼装 |
| 压缩 | 摘要行插入式折叠（DB 无损）+ 轮间清旧 | 面向「树」，不是面向「日志的 replace」 |
| 工具 | 32 个本地 + MCP；出口 24K 截断 | 工具按组开关；审批长在工具实现内 |
| 沙盒 | proot Alpine 容器 + PathGuard + 审批闸门 | **能力上强于 dsh 桌面默认**（真 Linux 容器、可 `apk add`） |
| 异步 | `workenv_bg_*` / `todo_write` / `schedule_*` / `agent_run` | 全部**进程内**，进程死 = 作业失联（知情取舍） |
| 子代理 | `agent_run` = 隐藏普通会话，复用主 runner | 一次性、不可续、不可列、不可发消息 |
| 装配 | Gradle + Koin 编译期 | 换实现 = 改代码 + 发版 |

---

## §4 逐轴深度对比

> 等级：**P0** = 不补则后面全部打折；**P1** = 能力面硬缺口；**P2** = 该补但不挡路；**不追** = 平台/产品边界。

### 4.1 十六轴总表

| # | 轴 | dsh | MineChat | 差在哪 | 等级 |
|---|---|---|---|---|---|
| 1 | 真相源 | 日志唯一真源，历史 `deriveMessages()` 派生 | 消息树为真，prompt 现算；日志只写不读 | **读口缺席** ⇒ 重放/审计/分支/fork 全无底座 | **P0** |
| 2 | 循环归属 | `core/agent-loop` 包，可整包替换 | `core:agent` 类（M1 已搬） | 归属已对；**可替换性**没有（无 `agentLoop` 接缝） | P1 |
| 3 | 投递 | `send/steer/followup/inject` + 两队列 + wakeup | `steer/followUp` + 两队列 | 缺 `inject`（只注入不唤醒）与 `send` 显式路由；`cancel` 无 cause | P1 |
| 4 | 扩展点 | **24 个**事件（waterfall/serial/emit） | **5 个**端口方法 | 拦截 = 改实现；无「不调 next 即短路」的语义 | **P0** |
| 5 | 工具注册 | 作用域注册（global + `agent.ctx`）、`restrict`、`guard`、`presentAs` | 全局 `ToolCatalog` 列表 + 组开关 | 无 per-agent 作用域、无单调 guard | **P0** |
| 6 | 工具流水 | pre-execute → execute → post-execute → result 四段 | `dispatch(name,args)` 一段 + 出口截断 | 无审批/超时/重试/结果改写/展示投影的统一位 | **P0** |
| 7 | 上下文组装 | section/context/tools/variable 四类提供方 + waterfall | ST 十三步单体 | 加一类上下文 = 改管线；无 section 模型 | P2（受 ST 约束） |
| 8 | 压缩 | seam 三动词 + `pressure`/`context-overflow` 两触发 + **log-only 三事件 + 一条 `surfaceOp:replace`** + 日志锁 + pruner/image-offload | 摘要行折叠 + 预算两段式（清旧 → 仍越线 → 摘要） | 产物形态不同：我们的压缩**不进日志**，只动树；崩溃无「遗留锁」可检测 | P2 |
| 9 | 溢出 | `spill` seam：`saveText → SpillRef{locator, bytes, retrievalHint}`；超 `maxInlineTokens` 换「首尾 + 地址」；保存失败回退内联 | 24K 截断 + 提示「改用文件重定向」 | 模型被**截断**而不是被告知**去哪取**；信息静默丢失 | P1 |
| 10 | 计量 | `token-meter`：回放快照（`logRevision` + `baseline` = usage 或 estimated）+ **节点级定价**（图片按路由视觉 token）+ `heuristicTokens` 供 shadow-price | 字符 ÷ 3 估算 + provider usage 增量 | 估算够用，但无法回答「这一步为什么贵、贵在哪条」 | P2 |
| 11 | 多 agent | subagent seam（6 提供方）+ 控制面 + workflow + agent-team + ralph | `agent_run` 一次性隐藏会话 | 无「可继续/可列/可发消息/可打断」；无编排脚本 | P1 |
| 12 | 执行世界 | fs / shell / subprocess / terminal / sandbox / lsp 六 seam | workenv（文件 + proot shell + bg）+ 原生 shell | 我们有更强的沙盒；缺 **terminal 多会话** 与 **通用 fs（不绑工作区）** | P1 |
| 13 | 治理 | approval（allowed-once，**无记忆**）+ permission-presets（把 sandbox 与 approval 捆成具名预设）+ user-questions + commands | 工具内 `ToolApprovalGate`（内存放行集）+ 会话配置 | 我们的闸门分散；无「预设」把沙箱与审批一起切 | P2 |
| 14 | 技能 | `ctx.skills` 分层注册表 + 六档根 + 两段式注入 + 调用策略 | **无**（只有调研文档） | agent 无法「加载一份操作手册」 | P1 |
| 15 | 会话查询/投影/遥测/标题 | 5 个消费面、全部从日志派生：query 14 法 / projection 同步纯单元 / telemetry 双通道 / title 唯一 provider / storage 域化 | 无（`netcapture` + `logcat` 属进程外取证） | 日志白写；排障仍是抓包；**没有一处代码在读 `core:session`** | P1 |
| 16 | 装配 / UI 扩展 / 协议面 | profile-bundle-patch-HMR + client modules + slots + web-server/api/sdk/acp | Gradle + Koin + Compose 静态 UI | **不追**（Android 无热加载 dex、无 HMR、无远程宿主需求） | 不追 |

### 4.2 深挖①：真相源——「模型可见即已记录」我们只做了一半

- dsh 的不变量是**双向**的：模型能看见的，必须在日志里（`agent/request` 明文禁止在此改写消息，「模型可见内容必须走已记录通道」）；日志能投影的，才是模型看见的（`deriveMessages()` 的唯一实现）。
- MineChat 目前只有**正向一半**：`prompt/assembled` 把「当次实际发送的 messages」编码成快照（这一步做对了，是 M0 最大的价值）；但**没有投影**——没人能从日志算出「第 N 步模型看到了什么」，读口 `SessionLogSource` 零消费。
- 后果（不是理论问题）：
  1. **不可重放**：`{{time}}` / `{{random}}` / 世界书按当前上下文激活 / 正则 / 摘要，全部在发送那一刻求值；快照能证明「发了什么」，但不能证明「为什么是它」。
  2. **分支/fork 无底座**：dsh 的 fork 是 `agents.create({seed})` + 日志前缀；我们的分叉是复制树行。
  3. **压缩不可审计**：压缩是对消息树做手术，日志里没有一条「这里发生过压缩」的事件。
  4. **排障仍靠抓包**：`netcapture` 是日志缺席的补偿机制。
- **比例本身就是答案**：dsh 62 个会话事件里 **57 个是 log-only**（占 seq、可回放、永不进模型历史），只有 5 个是 surface。也就是说它的日志**九成是审计账本**，一成是对话。我们的 8 类事件**全是对话骨架**（turn/step/tool/prompt），没有一条是为「审计、压缩、标题、作业、权限、计划、沙盒、子代理、工作区」留痕的——这不是「少写了几条」，是**日志的定位不同**：我们把它当调试旁路，dsh 把它当账本。
- 补法（与既有 M2 一致）：`deriveMessages()` + `prompt/assembled` 对拍测试（同一会话重放出的 messages 与当次快照**逐字节一致**），再谈「日志为真、树为投影」。

### 4.3 深挖②：事件面——26 vs 5，差的不是数量是「语义」

| dsh 扩展点 | 模式 | MineChat 有无对应 | 缺了会怎样 |
|---|---|---|---|
| `agent/pre-step` | waterfall（reject/enter） | 无（`assemble` 之前没有钩子） | 不能拒一步、不能换进入批次（如「工具结果里发现要中止」） |
| `agent/request` | waterfall（换调用配置，不能改消息） | 部分（`request(step, messages)` 端口） | 采样/模型/工具集的动态改写只能改端口实现 |
| `agent/request-error` | waterfall（`retry` 接管恢复） | 无（溢出恢复写在 `ChatAgentPorts` 里） | 重试策略不可插拔；每家 provider 的错判散在实现里 |
| `agent/turn-stopping` | serial | **有**（收口前重读 inbox） | — |
| `tools/pre-execute` | waterfall（allow/deny/ask） | **无**（审批在各工具内） | 加危险工具 = 各自实现审批；策略不可集中 |
| `tools/execute` | waterfall（超时/重试/指标） | 无（`dispatch` 一段） | 超时/重试只能写进工具 |
| `tools/post-execute` | waterfall（replace/enrich/block） | 无 | 结果改写（如脱敏、摘要回填）无处挂 |
| `tools/result` | emit | 无（事件由循环发，只记原文） | 观测者拿不到「钩子之后的最终结果」 |
| `llm/stream` | waterfall（可短路） | 无 | 不能 mock/录制/注入 |
| `system-prompt/assemble` | waterfall | 无（管线内部写死） | 见 §4.4 |

**关键差距不是「少 20 个钩子」，而是「钩子的形态」**：dsh 的 waterfall 允许监听器**不调 `next()` 就短路**（策略），也允许 `await next()` 后改写（中间件）；MineChat 的端口是**函数调用**——你要么在实现里 `if`，要么改接口。这就是「加一个功能动 feature:chat」的根因。

### 4.4 深挖③：上下文工程——两条路线对照

| 环节 | dsh | MineChat | 可借否 |
|---|---|---|---|
| 组装单元 | `PromptSection`（name/order/text/interpolate/complete）+ `PromptContext`（缓存安全、`required`）+ `variable` | ST 十三步（persona → 世界书 → 正则 → 预设条目 → 历史 …） | **不可直接借**（会破坏 ST 逐字节对拍）；可在管线**内部**预留「section 提供方」槽位 |
| 工具 schema 入 prompt | `tools(provider)` → `ToolProviderResult{schemas, knownNames}` → `request/header.tools` | 工具定义现拼进请求 | 可借「knownNames 区分『拼错』与『被作用域隐藏』」 |
| 提示词更新 | surface 0 号 `system/message` 原地 replace；支持 `systemPromptUpdate:'in-history'`（追加到缓存前缀之后） | 每步重拼全量 | 可借「前缀稳定」思想（ST 管线的 stable 前缀 = 卡 + 世界书，漂移项 = 时间/随机/摘要） |
| 压缩 | 事件化 + 选区算法（尾部 16% + 工具对边界）+ 失败分类（`busy/cancelled/changed/summary/commit/persistence`）+ `compaction/summary-error` 重试 | 摘要行 + 触发器 + 尾部保留 | 可借「事件化」与「工具对边界」；摘要行机制保留 |
| 大输出 | spill → 定位符 + 检索指引 | 24K 截断 | **可借**（且我们有文件系统，成本低） |
| 计量 | 回放快照 + 节点级 + 图片定价 | 字符估算 + usage | 可借「节点级」用于「为什么这条贵」的 UI |

**一句话**：dsh 的上下文是「可插拔的拼装 + 可审计的改写」；我们的是「可编辑的模板 + 不可见的现算」。**ST 的可编辑性是我们的护城河，别为了对齐 dsh 把它拆了**——要补的是「审计」与「溢出」，不是「改成 section」。

### 4.5 深挖④：工具流水线——dsh 的四段闸，我们的一个函数

```
dsh:   pre-execute(allow/deny/ask) → guard(单调拒绝) → execute(超时/重试/指标)
        → projectContent → post-execute(replace/enrich/block) → finalizeContent → result(emit)
MineChat: dispatch(name, args) → tool.invoke(args) → capOutput(24K)
```

| 能力 | dsh 落点 | MineChat 落点 | 影响 |
|---|---|---|---|
| 审批 | `pre-execute` 返回 `ask` → `ctx.approval` | `WorkEnvApprovalGate`（工具内） | 只有 workenv 有闸；新增危险工具要自己实现 |
| 放行记忆 | **无**（allowed-once，唯一记忆是审计日志对） | 内存放行集 `envId:toolName` | 我们更顺滑、更不可审计 |
| 超时 | `tools/execute` 包装 + `exec.signal`（`timeoutMs` 永不发给模型） | 各自实现（rg 15s、shell 分档） | 无统一截止，取消靠协程 |
| 并发 | `isConcurrencySafe(args)` 纯同步分类 + 独占屏障 + 有界池 + start 前**重新分类** | `runToolRound` 串行 for 循环 | 多读/多搜场景延迟线性叠加 |
| 结果改写 | `post-execute` 换 content / 换 value / block | 无 | 脱敏、摘要、折叠都无处挂 |
| 展示投影 | `presentCall` / `presentResult`（**纯函数**，UI 格式不得进模型结果） | `ChatMessagePart.Tool` + `工具diff预览`（UI 侧推） | 我们已做到「展示与模型分离」，方向一致 |

---

## §5 工具齐全度（68 vs 32）

### 5.1 总量与结构

| | dsh | MineChat |
|---|---|---|
| 工具名 | **68**（含 6 个实验/团队类） | **32** 本地 + MCP 动态 |
| 工具包 | 25 个 `tool-*` / `plan-mode` / `mcp-resources` / `plugin-*` | 1 个 `core:tools` 目录 + 4 个能力模块各带一组 |
| 分组 | 无「组」，靠 **作用域 + 权限预设 + restrict** | **7 个工具组**（knowledge/workenv/image/memory/agent/todo/schedule）+ 助手勾选 |
| 出口治理 | spill（不截断）+ pruner（8192/4096/1024） | 24K 硬截断 |
| 并发 | 分类器 + 屏障 + 池 | 串行 |

> 差异的实质：dsh 的工具面是**按能力分层的集合**（文件/终端/会话/多 agent/治理），我们的是**按产品功能分组的集合**（RAG/记忆/工作区/生图）。前者服务「通用 agent」，后者服务「我们的 agent」——两者都对，但**通用层缺了 10 个左右的底座工具**（见 5.4）。

### 5.2 逐工具矩阵（dsh 68 → MineChat 32）

| dsh 工具 | 我们的对应 | 判定 |
|---|---|---|
| `read` / `write` / `edit` / `read_image` | `workenv_read_file` / `workenv_write_file` / `workenv_edit_file` / **无** | 半：绑定工作区；**读图缺** |
| `glob` / `grep` | `workenv_glob` / `workenv_grep` | 等价（rg 优先 + Kotlin 回退） |
| `str_replace_editor` | `workenv_edit_file`（old_text 逐字匹配 ≠1 拒绝） | 等价 |
| `bash` / `pwsh` / 持久 shell | `workenv_shell`（proot）/ `workenv_native_shell`（危险模式） | 等价（**容器更强**） |
| `terminal_open/read/send/signal/close/list` | **无**（`ShellSession` 是内部件） | **缺**：无多会话终端 |
| `web_fetch` / `web_search` | `url_content` / **无** | 抓取**更强**（执行页面 JS）；**搜索缺**（模型自拼 URL） |
| `skill` | **无** | **缺**（含注册表） |
| `subagent` / `list_agents` / `send_message` / `interrupt_agent` / `list_subagent_models` | `agent_run` | **缺控制面**（不可续/不可列/不可发/不可打） |
| `workflow` / `ralph` / agent-team(9) | **无** | **缺**（编排层） |
| `job_list` / `job_output` / `job_kill` | `workenv_bg_*`（4 件） | 半：仅工作区进程，无通用作业面 |
| `schedule_*`（4） | `schedule_*`（4） | **等价** |
| `create_goal` / `get_goal` / `update_goal` | **无** | **缺**（长跑目标） |
| `exit_plan_mode` | **无** | **缺**（计划模式） |
| `todo_write` | `todo_write` | **等价**（内存态） |
| `ask_user_question` | **无** | **缺**（模型主动提问） |
| `present` | **无** | 缺（我们有附件/卡片，无「交付物」语义） |
| `session_search` / `session_trace` / `session_event_*`（5） | **无** | **缺**（日志不可查） |
| `list_mcp_resources` / `read_mcp_resource` / `list_mcp_resource_templates` | **无**（只接 MCP tools） | **缺** |
| `plugin_manager` / `plugin_market` | **无** | 不追（无运行期插件树） |
| `run_code`（PTC） | **无** | 不追（YAGNI；容器 shell 已能跑代码） |
| `lsp` | **无** | 不追（移动端无 LSP 生态） |
| `cordis_inspect_*` | **无** | 不追 |
| `stagehand_*`（浏览器 6 件） | **无**（`url_content` 覆盖抓取） | 不追 |
| `working_directory` / `load_workspace_dependencies` / `create_worktree` | **无** | 不追（无 git 工作树语义） |

### 5.3 MineChat 独有（dsh 没有）

| 工具 | 说明 |
|---|---|
| `generate_image` | dsh 只有图片**请求定价**，没有生图工具 |
| `moegirl_search/page/sections`、`hanime_search/details` | 垂直站点工具（产品差异点） |
| `url_content` | **执行页面动态 JS** 的抓取（WebView 内核）；dsh 的 `web_fetch` 是静态 HTTP + SSRF 校验 |
| `workenv_*`（14 件） | 工作区沙箱 + proot 容器 shell + 后台作业（dsh 的 bash 跑宿主 runtime，无容器） |
| `search_knowledge`、`memory_*`（4） | RAG 与记忆（dsh 靠 session-reference / spill 做类似事，形态不同） |

### 5.4 缺口三分类（决定「能不能补、值不值得补」）

| 类 | 工具 | 补法 | 成本 |
|---|---|---|---|
| **A 纯 app 内可补**（无平台依赖） | `read_image`、`ask_user_question`、`present`、`create_goal/get_goal/update_goal`、`exit_plan_mode`、`session_search`、`job_*`（通用化）、`web_search`（接一个搜索 API） | 加工具 + 加接缝；`session_*` 依赖日志读口 | 低–中 |
| **B 需容器/协议** | `terminal_*`（多会话 PTY）、`skill`（文件系统扫描 + 注入）、`workflow`（脚本 VM）、subagent 控制面（可继续会话 + 消息路由）、`*_mcp_resources`、stdio MCP | 复用 proot（已有）+ `ShellSessionManager`（已有）+ 新协议层 | 中 |
| **C 平台/产品不追** | `plugin_manager/market`、`run_code`(PTC)、`lsp`、`cordis_inspect`、`stagehand_*`、`create_worktree`、`working_directory` | — | — |

---

## §6 dsh 子系统清单 → MineChat 状态（「所有功能实现」总表）

| dsh 子系统 | 干什么 | MineChat | 状态 |
|---|---|---|---|
| `core/session` | 事件日志（62 事件 / 34 namespace） | `core:session`（8 类事件、JSONL、快照） | **半**（只写不读） |
| `session-persistence` | `create/open/stat/list` + 单写者 + write-behind + `flush` | 自写 JSONL（单消费者 + 16MB 滚动） | **半**（无 `flush` 屏障语义、无跨进程写所有权） |
| `session-query` | 14 法查询 + 17 错误码 | 无 | **无** |
| `session-projection` | 同步纯单元 + `asOfSeq` + 持久缓存 | 无（`ChatTimelineWriter` 是 UI 侧投影） | **无（但思路已有）** |
| `session-telemetry` | ledger/ops 双通道 + 脱敏 waterfall + OTLP | 无（logcat 抓取替代） | **无** |
| `session-title` | 唯一 provider + 钉住语义 + 请求留痕 | 会话标题（新建为空 + 抽屉可手改；无 provider 抽象、无生成请求留痕） | **半**（无 provider/无留痕） |
| `storage` | 域化 KV（json / sqlite 后端） | Room / DataStore / 各模块自建桶 | **有**（形态不同，不强求） |
| `compaction/*` | seam 三动词 + log-only 三事件 + 锁 + pruner | 摘要行 + 预算 | **半** |
| `spill/*` | 大输出落盘 + 定位符 | 24K 截断 | **无** |
| `token-meter` | 回放快照 + 节点级定价 | 字符估算 + usage | **半** |
| `core/system-prompt` | 提示词拼装 | ST 十三步管线 | **有**（形态不同） |
| `core/tools` | 注册表 + 流水线 | `ToolCatalog` + `ToolDispatcher` | **半**（无作用域/三闸） |
| `core/agent` / `agent-loop` | 句柄 + 循环 | `AgentLoop` + inbox | **有**（M1） |
| `core/scope` | 作用域原语 | 无 | **无** |
| `llm/*` | 适配器 seam | `ChatStreamRepository` 三格式 | **半**（加协议改代码） |
| `subagent/*` | 子代理 seam + 控制面 | `agent_run` | **半** |
| `workflow/*` | 编排脚本 | 无 | **无** |
| `jobs` | 后台作业 | `workenv_bg_*` | **半**（仅工作区） |
| `schedule` | 定时唤醒 | `schedule_*` | **有** |
| `goal` + `goal-round-driver` | 长跑目标 | 无 | **无** |
| `plan-mode` | 计划模式 | 无 | **无** |
| `skills` | 技能 | 无 | **无** |
| `fs` | 文件 seam | workenv 文件面 | **有**（绑工作区） |
| `shell` / `subprocess` | 命令/进程 | proot shell + ProcessBuilder | **有** |
| `terminal` | 持久 PTY | 内部 ShellSession（未暴露） | **半** |
| `sandbox` | 三模式沙箱 | proot + 原生 shell 危险模式 | **有（更强）** |
| `lsp` | 语义查询 | 无 | 不追 |
| `web` | 搜索 + 抓取 | `url_content` | **半**（缺搜索） |
| `approval` | 审批 seam | `ToolApprovalGate`（工具内） | **半** |
| `permission-presets` | 预设捆绑 | 会话配置 + 助手勾选 | **半** |
| `user-questions` | 阻塞提问 | 审批弹窗（不同物） | **无** |
| `commands` | slash 命令 | 无（UI 按钮替代） | **无**（可不追） |
| `workspace` | 工作区注册 | 助手 + workenv 归属 | **有**（形态不同） |
| `ptc-runtime` | 程序化工具调用 | 无 | 不追 |
| `plugin-manager` / `plugin-market` | 运行期插件 | 无 | 不追 |
| `hmr` / `config-editor` | 热更新 | 无 | 不追 |
| `web-server` / `api-*` / `sdk` / `acp` | 远程与协议面 | 无（纯本地 app） | 不追 |
| `client-modules` / `slots` / `web-client` | UI 插件 | Compose 静态 UI | 不追 |

---

## §7 缺口定级与路线

### 7.0 先说清「P0 是什么意思」（判据先行）

**P0 / P1 / P2 是我自造的分级词，不是行业术语**：P0 = priority 0，最高一档。它只有在「为达成什么目标」之下才有意义——所以上一版 §7 有个真问题：**我把「与 dsh 的差距大小」直接翻译成了「我们该做的优先级」**。差距大 ≠ 该做。

**harness 不止一种形态**（这是对上一版的更正）：事件溯源 + projection + profile/bundle/patch + HMR 都是 **dsh 的选择**，不是 harness 的定义。业界长期在跑的 harness 里，Claude Code 是「transcript + hooks + subagent」，aider 是「git 提交即状态」，Cline 是「检查点 + 任务历史」，Codex 是「sandbox + rollout 文件」——它们都没有 dsh 那套事件溯源与运行期插件树，照样能用。**真正所有 harness 都躲不掉的只有六件**：① 上下文预算与溢出 ② 工具错误可恢复 ③ 权限/审批 ④ 可中止、可恢复 ⑤ 至少一种可观测（日志或抓包）⑥ 提示词可改。其余全是路线选择。

所以我改用**与 dsh 无关的三条判据**（每条都问「不做的代价落在谁身上」）：

| 判据 | 问法 | 落在谁身上 |
|---|---|---|
| **兑现** | 是否让已经付过的成本不作废（M0 日志、workenv、记忆、RAG 都已投入） | 我们自己（沉没成本） |
| **解锁** | 是否是多条后续能力的前置（少了它，每加一个能力都要改 feature） | 后续每一个功能 |
| **可感** | 用户是否直接感知（任务成功率 / 延迟 / 信息保真），而不是只有开发者感知 | 用户 |

**三项全中 = P0；中两项 = P1；中一项、或只在 dsh 口径里重要 = P2；平台做不到 = 不追。**

同一份清单，在三种路线下 P0 完全不同：

| 缺口 | 兑现 | 解锁 | 可感 | 路线 A：harness 为内核 | 路线 B：产品优先 | 路线 C：最小维护 |
|---|---|---|---|---|---|---|
| 日志读口（`deriveMessages`） | ✅ M0 已付 | ✅ fork/审计/压缩 | ❌ 仅开发者 | **P0** | P2 | 不追 |
| 事件面四闸 | ❌ | ✅ 所有扩展 | ❌ 仅开发者 | **P0** | P2 | 不追 |
| 工具作用域（per-agent） | ❌ | ✅ 子代理/技能/权限 | ❌ | **P0** | P2 | 不追 |
| **spill（大结果落盘）** | ❌ | ⚠️ | ✅ **信息保真** | P1 | **P0** | P2 |
| **工具并发** | ❌ | ❌ | ✅ **延迟** | P2 | **P1** | P2 |
| **技能注册表** | ❌ | ✅ | ✅ **质量** | P1 | **P1** | P2 |
| 子代理控制面（可继续/列表/打断） | ⚠️ | ✅ | ✅ 能力 | P1 | P1 | P2 |
| 会话查询（排障） | ❌ | ⚠️ | ❌ 排障 | P1 | P2 | **P1** |
| 压缩事件化 / 计量 / 权限预设 / goal+plan | ❌ | ⚠️ | ⚠️ | P2 | P2 | 不追 |

**读法**：判据表里的「✅/⚠️/❌」是**原始事实**，三条路线是**不同的加权方式**——路线 A 给「解锁」加权（架构复利），路线 B 给「可感」加权（产品路线里用户当场能感觉到才算数），路线 C 只保留「排障/安全」两条底线。所以同一个 spill 在 A 是 P1、在 B 是 P0，不是自相矛盾，是两把尺子。如果你要的是「phone 上最好用的 agent 应用」，路线 B 的前三件是 **spill → 并发 → 技能**，日志读口只值 P2（够排障就行）；如果你要的是「harness 当内核、以后长成平台」，路线 A 才成立，而它的第一件必然是日志读口——因为那是 M0 已经付掉的账。**两条都没错，错的是拿 A 的排序当 B 的待办。**

**三条路线的人话版**（不看架构词，只看「你会得到什么 / 要付什么 / 什么时候感觉得到」）：

| | 路线 A：内核 | 路线 B：产品 | 路线 C：维护 |
|---|---|---|---|
| 一句话 | 把 MineChat 做成「手机上的 agent 运行器」，聊天只是它的第一个界面 | 把 MineChat 做成「这台手机上最好用的 agent」，不承诺给别人扩展 | 不扩能力，只修 bug 与安全 |
| 你得到什么 | 换模型 / 换沙盒 / 加工具 / 加技能 / 编排子 agent 都不用改 feature；以后能长成平台 | 工具不丢信息、多工具不慢、会按手册办事、子代理能接着聊 | 稳定、可排障、不出安全事故 |
| 你要先付什么 | ① 日志读口（M0 的账）② 事件面四闸 ③ per-agent 工具作用域；后续可能还要 M2 真相换位 | ① spill ② 纯读工具并发 ③ 技能注册表；架构债继续留着 | 排障追读 + 安全收口 |
| 用户什么时候感觉到 | 前 1–2 个月几乎无感（只有排障变快），之后「加功能变快」才显现 | **每一步都能当场感觉到**（结果更全、更快、更听话） | 一直无感（除了少出 bug） |
| 主要风险 | 内部返工大；M2 换真相源会把消息树降级成投影，回归面广 | 架构债累积，`feature:chat` 继续变大，越晚归位越贵 | 能力停滞 |
| 适合什么时候 | 确定要做平台 / 长期投入，且能接受一段「看不见」的施工期 | 想先让手上这台机器明显更好用 | 近期不想动 agent 能力 |

**它们不互斥**：路线 B 的三件本身就是 A 的子集/前置；A 的事件面也可以在 B 的施工里顺手做（先做同步 listener 列表，不追求 waterfall 语义）。**真正的分叉只有一个**：要不要把「日志为真 + 内核可替换」当成产品承诺（= 要不要做 M2 真相换位）。做了 = A；不做、只把日志当排障旁路 = B。

### 7.1 路线 A：harness 为内核（以下排序只在这条路线下成立）
| 级 | 项 | 为什么是这个级别 | 验收口径 |
|---|---|---|---|
| **P0-1** | **日志可读**：`deriveMessages()` + 重放等价测试 | 兑现判据（M0 已付）＋解锁判据（fork/审计/压缩事件化都靠它） | 同一会话重放出的 messages 与 `prompt/assembled` 快照**逐字节一致**（先覆盖纯文本轮） |
| **P0-2** | **事件面**：`agent/pre-step` / `agent/request` / `tools/pre-execute` / `tools/post-execute` 四闸（先做同步 listener 列表，不求 waterfall 语义） | 解锁判据：决定「加功能要不要动 feature:chat」；审批集中化的前提 | 新工具不写审批也能被统一闸拦；新上下文不改管线即可注入 |
| **P0-3** | **工具作用域**：注册表支持 per-agent 可见集（现有「组开关」上提为 scope） | 解锁判据：子代理/技能/权限都要求「同进程不同 agent 看到不同工具集」 | 子代理默认看不到 `workenv_native_shell`，父级不受影响 |
| **P1-1** | **会话查询工具**（`session_search` / `session_trace` / `session_event_*`） | 日志的**第一个真实消费面**，也是排障替代抓包 | 能按关键字跨会话检索并回溯到事件 seq |
| **P1-2** | **技能注册表 + `skill` 工具** | 可感（质量）＋解锁；成本低（调研文档已备） | 目录注入稳定（digest 变化才重发），正文按需加载 |
| **P1-3** | **subagent 控制面**（可继续 + `list_agents` / `send_message` / `interrupt_agent`） | 当前子代理是「一次性黑盒」；可继续才有「多轮协作」 | 子代理可续聊、可列、可打断；父级能收结果 |
| **P1-4** | **spill 落盘**（大结果换定位符） | 可感（信息保真）＋成本极低 | 超限结果落文件 + 返回路径与检索指引；模型可再读 |
| **P2-1** | 压缩事件化（`compaction/*` 进日志） | 只服务审计与回放，用户不可感 | 压缩在日志里有 start/summary/end 三事件 |
| **P2-2** | token 计量快照（节点级） | 只服务解释性 UI 与更准的压缩触发 | 每步可查询节点级 token 与基线 |
| **P2-3** | 权限预设（sandbox 与审批捆成具名预设） | 现有「会话配置 + 助手勾选」已够用 | 预设切换 = 两个 knob 原子写 |
| **P2-4** | goal / plan | 移动端价值中等 | 「连续 N 轮未完成不放弃」可验收 |
| **不追** | HMR / UI 插件 / 远程沙箱 / ACP / LSP / PTC / 插件市场 | 平台边界（Android 无热加载 dex、无远程宿主需求、无 LSP 生态） | — |

### 7.2 路线 B：产品优先（「手机上最好用的 agent」，不当平台）

| 顺序 | 项 | 理由（对应判据） | 备注 |
|---|---|---|---|
| **P0** | **spill** | 可感：24K 截断是**静默丢信息**，模型看不到「被砍掉了什么、去哪取」——直接伤任务成功率 | 我们已有文件系统，成本最低的一件 |
| **P1** | **工具并发** | 可感：多读/多搜索串行跑，延迟线性叠加 | `isConcurrencySafe` 那套分类器可以只做「纯读并行 + 其余独占」的最简版 |
| **P1** | **技能注册表** | 可感：让 agent 按一份操作手册做事，比堆工具更划算 | 目录注入 + 按需加载；已有调研 |
| **P1** | **子代理控制面** | 可感：当前子代理不能续聊 = 只能干「一问一答」的活 | 可继续 + 列表 + 打断 |
| **P2** | 会话查询 | 主要给开发者排障，不是用户价值 | 排障够用即可（按 sid 追事件） |
| **P2** | 日志读口 / 事件面 / 作用域 | 架构投资，产品路线下不构成瓶颈 | 等「加功能开始疼」再回头做 |

### 7.3 路线 C：最小维护（只修 bug 与安全，不扩架构）

只做两件：**① 会话查询/日志追读（排障用）② 安全面收口（native shell 审批、密钥、备份）**；其余全部不追。适用于「先把现有体验打磨稳、不打算再扩 agent 能力」的阶段。

### 7.4 与既有方案的关系（不推翻，只排序）

- `design/功能/Agent运行时/方案.md` 的 **M0/M1 已完成**；路线 A 的 P0-1/P0-2 正是那份方案的「M2 前半」（真相换位的前置）。
- 路线 A 建议插入顺序：**P0-1（读口）→ P0-2（事件面）→ P0-3（作用域）→ P1-4（spill，最便宜）→ P1-1（查询）→ P1-2（技能）→ P1-3（子代理控制面）**。
- 路线 B 建议插入顺序：**spill → 并发 → 技能 → 子代理控制面**；日志与事件面留到「加功能开始疼」再动。
- 三条纪律（只在路线 A 的「日志为真」阶段生效）：
  1. **单向写**：日志写、树读；树必须可重建，禁止两边都能改。
  2. **快照只存 hash + 元数据**：正文可重建，别把日志撑爆。
  3. **投影只在后台/调试跑**：不进首字延迟路径。

### 7.5 如果只做三件事

**路线 A 版**：① `deriveMessages()` + 对拍测试（兑现 M0）② `tools/pre-execute` + `agent/pre-step` 两个同步钩子（把「加功能动 feature」变成「挂一个监听器」）③ `spill`（24K 截断换成「落盘 + 定位符」）。

**路线 B 版**：① `spill` ② 纯读工具并发 ③ 技能注册表（+ `skill` 工具）。——这三件都不碰架构承重，全是用户当场能感觉到的改动。

---

## §8 一句话对照

| | dsh | MineChat |
|---|---|---|
| 它是什么 | Agent **操作系统** | Agent **应用** |
| 内核 | 6 个 core 包 + 99 个 ctx 键 | 1 个 `AgentLoop` + 5 个端口 |
| 扩展 | 24 个事件 + 305 个包 + 4 层 patch | 5 个端口 + 编译期模块 |
| 真相 | 日志（可读、可投影、可迁移） | 树（可编辑、可分支）+ 旁路日志（只写） |
| 工具 | 68（通用底座） | 32（产品差异） |
| 强项 | 可替换、可审计、可编排 | 可编辑注入、容器沙盒、移动端体验 |
| 缺的 | 移动端与「可编辑提示词」 | **内核边界**（读口 / 事件 / 作用域） |

---

## §9 资料源

**官方（一手）**
- 文档站（91 篇 `.md`，含生成目录）：`https://deepseek-harness.github.io/deepseek-harness/` — `reference/subsystems/*`、`reference/tool-catalog.md`、`reference/config-catalog.md`、`reference/capability-seams.md`、`reference/persistence-catalog.md`、`reference/agent-lifecycle.md`、`reference/tool-execution-pipeline.md`、`reference/cookbook/*`、`develop/*`。
- 本机装机清单：`D:\DsHerness\resources\app.asar` → `dsh/package.json`（305 依赖 / 297 个 `dsh-*`）。
- 本机压缩行为取证：`design/临时/DeepSeekHarness压缩机制技术文档.md`（166 个会话 / 121 次成功压缩的真实数字）。

**外部（旁证，已辨伪）**
- [七牛云：DeepSeek Harness 的「一切皆插件」，和 MCP 到底是不是一回事？](https://news.qiniu.com/archives/1793325329206) — 分层判断（Cordis 管装配、MCP 管能力）可用；其余细节以官方为准。
- [阿里云：基于 DeepSeek Harness 框架与 Cordis 内核的构建及部署教程](https://developer.aliyun.com/article/1776939) — 关于 Cordis 的 `ModuleLoader` / 四阶段生命周期描述**与官方不符**，仅作生态热度旁证。
- [DeepSeek 官方 harness 产品页](https://www.deepseek.com/en/harness/) — 「Everything is a plugin」「公开预览」口径。

**仓库内既有对照（不重复造）**
- `design/临时/MineChat与Harness架构对照与方向评估.md`、`design/临时/Harness原语缺口与插件路线分析.md`、`design/临时/Agent技能加载机制技术文档.md`、`design/功能/Agent运行时/方案.md`（M0/M1 权威）、`design/docs/待办清单.md` #61。
