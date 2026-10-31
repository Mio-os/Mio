# Harness 原语缺口分析：我们缺的是「运行时」吗

> 2026-11-01 · 架构体检（**零代码改动**）。对照对象 = DeepSeek Harness（`dsh`）官方架构（`docs/architecture.zh.md@47f9438`）。
> 前置口径：MineChat = 以 Agent 运行器为核心的 harness（`architecture.md` §1）；RP 是产出场景。
> 本文回答三问：① 按 harness 最原始的定义，我们缺哪些原语；② 缺的是不是「运行时」；③ 「自己给自己写插件」在原生安卓上到底卡在哪。

---

## §0 结论

1. **不缺运行时**。MineChat 已经有两层执行运行时：**ART（Kotlin/协程）+ proot Alpine 容器**（后者能 `apk add`，能起任意进程，且网络命名空间与 app 共享——`127.0.0.1` 通）。Node 只是 DSH 的宿主语言，**不是 harness 的构成要件**。
2. **缺的是四件原语**：① 真相源（事件日志）② 接缝（Service/Provider/Consumer 三角）③ 装配（配置即组合 + 运行期注册）④ 自我改装面（agent 能改自己的行为，不只是加工具）。
3. **另有四处半成品**：循环归位、上下文分段、工具并发、异步生命周期。
4. **插件卡的不是语言，是载体**：没有 manifest 格式、没有安装/启停/发现/撤销的生命周期、没有 per-agent 作用域、没有 `stdio` 传输（`McpClient.kt:48` 直接抛「STDIO 传输在 Android 上不受支持」）。
5. **最短路径不是嵌 JS 引擎，而是「容器内进程 + MCP」**：agent 在 `/workspace` 写一个 node/python 服务 → `workenv_bg_run` 起进程 → app 用 HTTP/SSE 连 `127.0.0.1` → 工具自动长出来。这条路需要的四个小件，比嵌 V8 便宜一个数量级，而且天然隔离、天然可审批。

---

## §1 把 harness 拆成 10 个原语

判据：**这个东西能不能在不改产品代码的前提下被替换/扩展**。能 = 有；能但要改代码 = 半；不能 = 无。

| # | 原语 | DSH 形态 | MineChat 现状 | 判定 |
|---|---|---|---|---|
| 1 | 模型接缝 | `ctx.llm` 适配器注册 | `ChatStreamRepository` 三格式（OpenAI/Claude/Gemini），加协议 = 改代码 | **半** |
| 2 | 主循环 | `core/agent-loop` 包，本身是插件 | `ChatGenerationRunner`（`feature/chat`，286 行 while）+ `TaskAgentRunner`（`core/domain`）**两套** | **半** |
| 3 | 工具面 | `ctx.tools` 作用域注册表 + 三道 waterfall | `ToolCatalog/Dispatcher` + 工具组 + 24K 帽 + 审批 | **有**（缺作用域/并发/waterfall） |
| 4 | 上下文组装 | prompt sections + 四道事件 | ST 十三步单体管线（`core:domain/prompt`） | **半**（无 section 模型） |
| 5 | 上下文压缩 | `compaction/*` 事件 + 前缀缓存契约 | 摘要行折叠（DB 无损）+ 轮间瘦身 | **有**（形态不同，可接受） |
| 6 | 状态/真相源 | append-only 日志，历史派生 | Room 消息树 + 每次现拼 prompt | **无** |
| 7 | 执行世界 | `ctx.sandbox` / `ctx.fs` / `ctx.subprocess` seam | proot 容器 + PathGuard + 审批闸门 | **有（且强于桌面默认）** |
| 8 | 多智能体 | agents 注册表 + inbox + goals + subagent seam | 子代理 = 隐藏普通会话（复用主循环） | **有**（缺 inbox/goals） |
| 9 | 组合/装配 | profile → bundle → patch，运行期插件树 | 编译期 Gradle 模块 + Koin | **无** |
| 10 | 自我改装 | Creator mode：agent 写插件 → 装 → 生效 | 无（agent 只能调已编好的工具） | **无** |

**统分：3 无 · 4 半 · 3 有。** 缺的正好是「让 harness 变成平台」的那三件，不是「让它能跑」的那几件——**能跑的部分你们已经很完整了**。

---

## §2 四个真缺口

### 2.1 真相源：没有日志（最根本）

- DSH 的运行时不变量：**模型可见即已记录**；消息历史是 `deriveMessages()` 投影。
- MineChat：`message` 表是真相，prompt 是 `f(配置, 历史, 时间)` 现算——`{{time}}` / `{{random}}` / 世界书按当前上下文激活 / 压缩摘要，全部在发送那一刻求值，**不留痕**。
- 直接后果：不可重放、不可审计、不能做「同一轮重发看差异」、压缩只能对树做手术、`netcapture` 成了补偿机制。
- 这一条不修，§2.4 的自我改装也没法验证（改了行为，怎么知道下一轮真的变了？）。

### 2.2 接缝：没有「一个提供方换掉整个能力」

- DSH：Service Definition / Provider / Consumer 三角；把 fs+process 指向远程沙箱，Bash/PTY/LSP 一起搬走，消费方零改动。
- MineChat：`core:workenv`、`core:knowledge`、`core:memory`、`core:tools` 都是**具体实现模块**，Koin 直接绑实现；「换一个沙箱」= 改模块 + 改 DI + 改消费方。
- 判据测试：**能不能在不改任何 feature 的前提下，把 workenv 换成远程沙箱？** 现在不能。

### 2.3 装配：没有「配置即组合」

- DSH：490 行 YAML / 129 个插件行，主循环也是其中一行；`--dump-config` 打出来任何一行都能被 patch 顶掉。
- MineChat：一种构建 = 一种产品；没有 profile（web/headless 那种变体）、没有 patch overlay、没有运行期注册。
- 这不是「移动端做不了」，而是**没做**：Kotlin 完全可以在启动时按配置组装一棵对象图（Koin 已经在做静态版）。

### 2.4 自我改装：agent 改不了自己的行为

- DSH 的出圈点之一：agent 用聊天写一个插件、装上、当场生效（产品页 Creator mode 实证）。
- MineChat：agent 能调工具，但**不能改变自己的工具集、提示词段、循环策略**。
- 注意：这一条**不需要**「运行期插件树」也能做 80%——见 §5 路线 A。

---

## §3 四处半成品（能跑，但会在扩展时咬人）

| # | 位置 | 症状 | 何时咬人 |
|---|---|---|---|
| 3.1 | `ChatGenerationRunner`（feature） + `TaskAgentRunner`（core） | 两个循环、两种语义，主循环还在展示层 | 任何「改循环」的需求都要动 feature |
| 3.2 | ST 十三步单体管线 | 无法插入「section 提供方」（技能目录、环境信息、记忆摘要）；无前缀缓存契约 | 想加一类新上下文，只能改管线 |
| 3.3 | `runToolRound` 串行（`ChatParts.kt:81`） | 一轮多调用逐个跑 | 并行子代理/批量读取时延迟线性叠加 |
| 3.4 | 异步作业注册表在内存 | 进程死 = 作业失联 | 长任务被系统回收（Android 常态） |

---

## §4 「运行时」辨析：三层，别混

| 层 | 是什么 | MineChat | 结论 |
|---|---|---|---|
| **执行运行时** | 跑代码的东西 | ART + 协程 + proot Alpine（`apk add` 可用，`resolv.conf` 已修，`INTERNET` 已声明，`usesCleartextTraffic=true`） | ✅ **有，而且不止一层** |
| **扩展运行时** | 注册/发现/撤销/作用域 | 无（Koin 静态图） | ❌ 缺 |
| **装配运行时** | 配置即组合、可 patch | 无 | ❌ 缺 |

**关键判断**：Cordis 给 DSH 的是「注册即副作用、卸载即撤销」的**语义**，不是 Node 的能力。同样的语义在 Kotlin 里可以用 `Registry<T>` + `Closeable` 作用域 + Koin 子图实现——**语言不是障碍，抽象没做才是**。

**唯一真·平台限制**：Android 不能热加载任意 dex（且应用商店政策禁止），所以「第三方**代码**插件」必须走「容器内进程」或「解释器」；「第三方**声明**插件」完全不受限。

---

## §5 插件三条路（按性价比排序）

| 路线 | 形态 | 覆盖 | 成本 | 风险 | 建议 |
|---|---|---|---|---|---|
| **A 声明式插件** | JSON/YAML manifest：prompt sections / 工具声明（HTTP 端点）/ 技能 / 渲染 schema | ~80% 的插件诉求 | 低（无代码执行） | 低 | **先做** |
| **B 容器内 MCP 服务** | agent 在 `/workspace` 写 node/python 服务 → `bg_run` 起进程 → app 连 `127.0.0.1:PORT`（HTTP/SSE）→ 工具自动注册 | 真正的「自己写插件」 | 中（4 个小件） | 中（要审批 + 出网策略） | **次做，价值最高** |
| **C 嵌入 JS 引擎** | QuickJS/J2V8 跑纯逻辑插件 | 渲染/转换类 | 中高（引擎 + 沙箱 + 绑定层） | 高（无 DOM、无生态、调试难） | **不做**，除非 A/B 都不够 |

**路线 B 缺的四个小件**（都能在现有模块里加，不破架构）：

1. `mcp_register` 工具：写 `McpServer` 行 + 立即连接 + 归入某工具组（现在 MCP 只能用户在 UI 手配）。
2. **进程监督**：插件服务随 app 启动拉起、崩溃重启、随工作区删除而停（复用 `ShellSessionManager` 的会话/冷却骨架）。
3. **`stdio` 传输**：见 §6——这是把 npm/PyPI 生态接进来的钥匙。
4. **安装审批**：插件安装 = 一次显式用户批准（复用 `ToolApprovalGate` 形态），并把「装了哪些插件」做成可撤销清单。

---

## §6 被忽略的硬缺口：`stdio` 传输

- 代码现状：`McpClient.kt:48` —— `McpTransport.STDIO -> throw McpException(-1, "STDIO 传输在 Android 上不受支持")`。
- 现实：MCP 生态里大量本地服务器是 **stdio 形态**（`npx` / `uvx` 起一个进程，走 stdin/stdout 的 JSON-RPC）。只支持 SSE/HTTP，等于**主动放弃大半个生态**。
- 但 MineChat 恰好有能力补：**app 能 spawn 进程**（rg/shell 已在做），**proot 能跑任意 Linux 程序**（Alpine + `apk add nodejs`/`python3`）。
- 所以最短路径 = **stdio-over-proot**：`McpSession` 增加一个「进程型传输」，用 `proot ... <cmd>` 起子进程，读写其 stdin/stdout 做 JSON-RPC 分帧。一次实现，同时解锁：
  - 生态里的既有 MCP 服务器（容器内跑）
  - agent 自己写的插件（路线 B，甚至不需要 HTTP 端口）
- 注意两点：① `apk add` / `npm i` 需要出网，得走审批；② 进程随 app 死，需要 §5 的监督件兜底。

---

## §7 缺陷定级

| 级别 | 项 | 理由 |
|---|---|---|
| **P0** | 真相源（无日志） | 不修则 replay/审计/自我改装验证全部落空；且是 P1–P3 的地基 |
| **P0** | 循环归位（两套循环） | 越晚拆越贵；`feature:chat` 已是最大模块 |
| **P1** | 接缝（provider 可换） | 决定「换执行世界」能不能零改消费方 |
| **P1** | `stdio` 传输 + 插件载体（manifest/生命周期） | 决定插件生态能不能进 |
| **P2** | 上下文 section 化 + 前缀缓存契约 | 省钱 + 可扩展；不紧急但会持续放血 |
| **P2** | 工具并发 | 延迟问题，量级可测后再动 |
| **知情项** | 动态 dex / UI 插件 | Android 平台限制，不做；用声明式 UI schema 替代 |

---

## §8 最小可行改造（M0–M3）

- **M0（1–2 周）**：事件日志影子双写 + `prompt/assembled` 快照。零行为变化。
- **M1（2–4 周）**：`core:agent` 抽核（循环 + 四个 hook）+ `Registry<T>` 化（工具/模型/压缩策略），feature 变 adapter。
- **M2（2–3 周）**：`stdio`-over-proot + `mcp_register` + 进程监督 + 安装审批 ⇒ **「自己写插件」闭环**。
- **M3（按需）**：prompt section 化（技能目录/环境信息/记忆摘要作为 section 提供方）+ 前缀缓存契约。

> 一句话：**M0 让行为可重放，M1 让循环可替换，M2 让能力可自长，M3 让上下文可组合。** 四步走完，才叫「harness 为核心」而不只是「有工具的聊天」。

---

## §9 附录：两种「循环」到底差在哪（§3.1 的展开）

「两套循环」这个说法太抽象。两边**都有 `while`**，区别不在写法，在「循环是什么东西」。

### 9.1 我们的：一次函数调用里的 while

```kotlin
// feature/chat/ChatGenerationRunner.kt:135
suspend fun generate(...) {                 // ← 一次调用 = 一个回合
    var messages = assemblePrompt(...)      // 局部变量
    while (true) {
        val toolCalls = stream(messages)              // 请求 + 流式
        if (toolCalls.isEmpty()) { persist(); break } // 模型不调工具 = 收口
        messages += assistantMsg + runTools(toolCalls)
        messages = compact(messages)                  // 轮间瘦身
    }
}   // 返回 → 循环没了、messages 没了、那一轮的 prompt 也没了
```

特征：循环**活在一次调用里**；发下一条消息 = 再调一次，从零拼一遍。`ChatGenerationHost` 让它跨页面保活，但**不跨回合**——它保的是"这一次调用别被导航打断"，不是"一个常驻的 agent"。

### 9.2 Harness 的：常驻句柄 + 可替换的 driver

```ts
interface Agent {                    // 插件都对着它编程
  readonly inbox: Inbox              // next-turn / next-step 两条队列（持久投影）
  send(m, target, wakeup): void      // 投递 + 可选唤醒
  steer(m); followup(m); inject(ctx) // 预设别名：下一步 / 下一轮 / 只注入不唤醒
  whenIdle(): Promise<void>
}

agentLoop.run(agent) {               // 驱动它的服务（本身是插件，可整个换掉）
  for (;;) {
    const batch = agent.inbox.claim('next-step')  // ← 领消息，而不是「等上一次结束」
    emit('agent/pre-step', batch)                 // 插件可 reject / 改写
    openStep(); stream(model); appendToLog()
    runTools()                                    // tools/pre-execute → execute → post-execute
    if (!owesWork) emit('agent/turn-stopping')    // 数据决定收不收口
  }
}
```

⚠ **别把两个"循环"混为一谈**：Node 的 event loop 是**宿主调度**（在 `await` 处让出）；`agent-loop` 是**业务循环**（turn/step）。换成 Kotlin 协程，宿主那层是等价的，差的只是业务那层。

### 9.3 差在哪

| | MineChat | Harness |
|---|---|---|
| 循环是什么 | `suspend fun` 里的 `while` | 有 inbox 的 `Agent` + driver 服务 |
| 谁拥有 | `feature/chat` 的类 | `core/agent-loop` 包（可替换） |
| 活多久 | 一次调用 | 随会话常驻 |
| 下一步由什么驱动 | 上一步的工具结果 | **inbox 里的新输入 / 唤醒**（可以是上一步，也可以是外部事件） |
| 状态住哪 | 局部变量 `messages`/`parts` | 会话日志（每步从日志派生） |
| 生成中插话 | 做不到（只能取消重来） | `steer()` → 下一步带上 |
| 外挂扩展 | 改源码 | 四个事件点，插件挂上去 |

### 9.4 这直接决定四件现在做不到的事

1. **生成中插话**：`messages` 是局部变量，外面够不着 ⇒ 只能取消重发。
2. **后台作业 / 定时唤醒**：现在是「伪造一条用户消息 → 新开一轮」；Harness 是 `send(..., wakeup: true)` 叫醒同一条循环。
3. **换停止策略**（如「连续两轮没调工具就收」）：要改源码；Harness 挂 `agent/turn-stopping`。
4. **回放这一轮**：那一轮的完整 prompt 只存在于内存，函数返回即蒸发。

### 9.5 但已经走了一半

`ChatGenerationHost` 是**进程级常驻宿主**，已经具备「常驻」的一半。缺的是三件：**inbox（可投递队列）+ 唤醒（wakeup）+ 每步边界事件**。

所以 M1「循环抽核」不是重写，是**搬家**：

```
ChatGenerationRunner.generate()  →  薄壳：agent.send(msg); agent.whenIdle()
真正的循环 → core:agent/AgentRuntime（inbox + step 边界 + 4 个 hook）
```

**UI 一行不用改**（回调签名保留），但上面四种能力一次性到手。