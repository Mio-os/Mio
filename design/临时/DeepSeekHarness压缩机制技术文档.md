# DeepSeek Harness 上下文压缩（Compaction）机制技术文档

> 截至 2026-10-28。对象 = 本机在跑的 **DSH 0.2.1-rc.3**（`D:\DsHerness`，profile = `~/.dsh/profiles/desktop`）。
> 取证方式：解包 `resources\app.asar` 读 `@deepseek-ai/dsh-compaction*` 全部 `lib/index.js` 与 README，再对本机 166 个会话日志（`~/.dsh/sessions/**/session.v4.jsonl.zstd`）做全量复算，取出 **121 次成功压缩** 的真实数字回填。
> 结论如与官方文档措辞冲突，以代码与实测为准（README 只作索引）。

---

## 0. 结论速览（TL;DR）

| 问题 | 答案 |
|---|---|
| 谁来压 | `@deepseek-ai/dsh-compaction-basic`（后端），`dsh-compaction` 只是契约壳，自己不压 |
| 自动怎么触发 | ① 每个 **agent step 派发前**（`agent/pre-step` 串行监听器）查一次 token 压力；② 提供方报 `CONTEXT_WINDOW_EXCEEDED` 时的一次性恢复 |
| 手动怎么触发 | 聊天框输入 `/compact`（`dsh-command-compact` → `compactNow()`），**不看阈值**、不占模型轮次 |
| 触发线 | `floor(min(W × 0.8, W − O − 65536))`，W = 模型 contextWindow，O = 该请求的输出预留 |
| 保留多少 | 尾部逐字保留 `floor((W − O) × 0.16)` 个 token；**不是「保留 N 条」** |
| 压缩多少 | 没有单独的比例参数——**除保留下来的尾部，前面全压**（受「不切开工具对」与「首个非 system 节点」两条边界约束）|
| 放在哪里 | 会话日志里一条 `user/message`（`surfaceOp: replace`），内容 = 前言 + `<compacted-summary>` + 8 段摘要；原事件全部留在日志中 |
| 谁决定保留哪些 | `selectCompactableRange()`：从尾部按 token 累加、再向前对齐工具调用/结果配对边界 |
| 横向比下来差在哪 | pruner 跑晚了（29% 的压缩前刚剪过仍越线）、`headroomTokens` 对小窗口过粗、大窗口保留无上限、失败无断路器 → 见 §11–§12 |

---

## 1. 体系：六个包，各管一段

`@deepseek-ai/dsh-base` 的 `cordis.patch.yml`（第 349–358、424–436 行）无条件挂载：

```yaml
- id: token-meter               # 唯一的尺子（每 token 4 字符启发式 + 路由图片定价）
- id: compaction-basic          # 策略 + 摘要后端（无 config ⇒ 全默认）
- id: command-compact           # /compact 手动入口（后端无关）
- id: tool-result-pruner        # thresholdChars 8192 / head 4096 / tail 1024
- id: image-offload             # 图片预算超限时换占位符，不属文本压缩
- id: session-checkpoint-policy # 压缩前后落盘的耐久屏障（与压缩正交）
```

| 包 | 职责 | 关键事实 |
|---|---|---|
| `dsh-compaction` | 契约（seam）：`compactIfNeeded` / `compactNow` / `compactRegion`、`compaction/*` 事件、锁 | **单独挂它什么都不会压** |
| `dsh-compaction-basic` | 策略（压力/保留/重试）+ 摘要（`ctx.llm.stream()`） | 唯一实现，含全部默认值 |
| `dsh-command-compact` | `/compact` | 不接受参数；busy 就报错，不排队 |
| `dsh-token-meter` | `measure(session)`：`totalTokens` / `surfaceTokens` / `nodes[]` | 无 config；每 token 4 字符，CJK 严重低估 |
| `dsh-compaction-tool-result-pruner` | 超大工具结果头尾裁剪 | **只在压缩已触发后**运行，可能因此省掉一次摘要调用 |
| `dsh-compaction-image-offload` | 图片超预算换文本占位 | 由 `IMAGE_OFFLOAD_REQUIRED` 触发 |

当前 desktop / web 两个 profile 的 `cordis.patch.yml` **都没有覆盖 `compaction-basic`**（只有 llm/UI/agency 之类），所以实际生效的就是上表默认值。

---

## 2. 触发：三条路径

### 2.1 自动 · 压力（主路径）

监听器挂在 `agent/pre-step`，串行执行，**每个 step 派发模型请求前跑一次**（不是每条消息、也不是每轮只在开头跑一次——一轮里工具循环跑 30 步就查 30 次）：

```js
ctx.on("agent/pre-step", async ({ agent, signal }, next) => {
  if (!signal.aborted) try {
    const result = await this.compactIfNeeded(agent, "pressure", signal);
    ...
  } catch (error) { /* 记 warning，继续本轮 */ }
  return next();
});
```

`compactIfNeeded(…, "pressure")` 的判定顺序（`lib/index.js` 915–962 行）：

1. `routedTarget(session)`：取最近一次 `request/header` 的 provider/model，取不到 ⇒ `null`（不压）。
2. `resolveTargetPolicy()` 合并 `modelPolicies` 覆盖。
3. `measurement = ctx.tokenMeter.measure(session)`。
4. `llm.resolveModelInfo()` 拿 `contextWindow`；拿不到 ⇒ 抛目标专属配置错误（同目标只警告一次）。
5. **算阈值** `resolveCompactSpec(policy, W, O)`，见 §3。
6. `if (measurement.totalTokens < spec.thresholdTokens) return null;` ← **唯一的分界线**。
7. 超线 ⇒ 先调 `toolResultPruner.pruneSession()`，**重新 measure**；若已被剪到线下 ⇒ 直接返回，不做摘要。
8. 仍超 ⇒ `selectCompactableRange(session, measurement, spec.retainTokens)` 选范围，跑一次 `compactRegion()`。
9. 再 measure；仍超 ⇒ `compactionRetries`（默认 1）允许再来一次，共 **2 次尝试**；还是超就抛 `compaction still above threshold after 2 compaction attempts`（记 warning，本轮继续跑——不会把请求卡死）。

> 实测：129 次自动压缩里 **114 次（88%）落在阈值 99%–105%** 区间；15 次高于 105%（最高一次 3.67× 阈值），全部发生在长工具循环的中途——压力是在下一个 step 边界才被发现的，单步里塞进去的 token 没人拦。

### 2.2 自动 · 上下文溢出恢复

```js
ctx.on("agent/request-error", async ({ agent, failure, signal }, next) => {
  if (failure.code !== CONTEXT_WINDOW_EXCEEDED_CODE || signal.aborted) return next();
  ...
  if (retries >= policy.maxOverflowRetries) return next();       // 默认 1 次
  const generation = agent.session.surface.replaceGeneration;
  result = await this.compactIfNeeded(agent, "context-overflow", signal);
  if (signal.aborted || session.surface.replaceGeneration <= generation) return next(); // 没真改表层 ⇒ 不重试
  return { kind: "retry" };
});
```

**绕过阈值与保留策略**：`retainTokens = 0`，即「一次最大幅度的平衡头部缩减」（`selectCompactableRange(session, measurement, 0)`）——除了系统提示词与最少一个不可分单元，前面全压。只有表层 `replaceGeneration` 真的前进了才授权重试，防止空转。

### 2.3 手动 `/compact`

```
聊天框输入 /compact
 → dsh-command-compact（命令注册表注册名 "compact"，无参数，带参数回 "Usage: /compact (no arguments)"）
 → ctx.compaction.compactNow(agent, signal, commandId)
 → agent.runMaintenance(...)   // 预留空闲接纳，期间进来的提示词排队、压缩结束后才开始
 → selectCompactableRange(measure(session), retainTokens = 0)   // 不看阈值！
 → compactSurfaceRegion(..., { owner: null, stability: "selected-span", flush })
```

不可用条件（都是 `ManualCompactionError`，UI 有固定文案）：

| 情形 | code | 用户看到 |
|---|---|---|
| 有未闭合的 `compaction/start`（锁在），或 agent 不在 idle | `busy` | "Compaction is unavailable because this process has an active compaction, or the agent is not idle." |
| 没有可压的历史（`selectCompactableRange` 返回 null） | — | "No compactable history yet."（成功态） |
| 选区在摘要期间变了 | `changed` | "The history selected for compaction changed…" |
| 摘要没变小 / 失败 | `summary` | "Compaction could not produce a useful summary…" |
| 提交没干净完成 | `commit` | "Compaction did not finish cleanly…" |
| 会话存不下去 | `persistence` | "Compaction finished, but the session could not be saved." |

**手动与自动的差别只有三处**：不比较阈值、`retainTokens = 0`、`owner = null`（标记对写 `turn: null`，不要求有打开的轮次）。剩余逻辑（选区、摘要、事务、落点）完全同一份代码。

> 实测：本机 129 次压缩中 **手动 = 0 次**，全部是自动压力触发。`/compact` 从未被用过。

---

## 3. 数值：到底是多少？

### 3.1 四个输入

| 符号 | 含义 | 来源 |
|---|---|---|
| `W` | 模型上下文窗口 | 适配器 `info.context.contextWindow`（日志里的 `request/context` 事件同源）|
| `O` | 本请求输出预留 | `session.requestHeader().config.maxTokens` ?? 适配器 `defaultMaxTokens` ?? **0** |
| `B` | `headroomTokens` | 默认 **65536** |
| `maxTokens` | 摘要请求输出上限 | 默认 = `headroomTokens` = **65536** |

### 3.2 两个比例（`config.ts` / `resolveCompactSpec`）

```js
thresholdRatio = 0.8    // 默认
retainRatio    = 0.16   // 默认

messageBudget  = W - O
pressureBudget = W - O - B
thresholdTokens = floor( min(W * thresholdRatio, pressureBudget) )
retainTokens    = floor( (W - O) * retainRatio )     // 或用绝对量 retainTokens 覆盖
```

配置校验（加载期 fail-fast，任一不过插件直接拒绝）：

- `thresholdRatio` ∈ (0, 1]，`retainRatio` ∈ (0, 1]，且 **`retainRatio < thresholdRatio`**（否则无从保留）；
- `retainRatio` 与 `retainTokens` **互斥**；
- `messageBudget > 0`、`pressureBudget > 0`（`W ≤ O + 65536` 的模型直接不可用）；
- `retainTokens < thresholdTokens`；
- `headroomTokens` 为负、token 数非整数、`modelPolicies` 重复、未知键 —— 一律加载即失败。

### 3.3 五个真实窗口的落地数字

| W | O | 阈值 `thresholdTokens` | 阈值占 W | 保留 `retainTokens` | 保留占 W |
|---|---|---|---|---|---|
| 262,144 | 0 | **196,608** | 75.0% | **41,943** | 16.0% |
| 262,144 | 32,000 | 164,608 | 62.8% | 36,823 | 14.0% |
| 1,000,000 | 32,000 | 800,000 | 80.0% | 154,880 | 15.5% |
| 1,000,000 | 256,000 | 678,464 | 67.9% | 119,040 | 11.9% |
| 128,000 | 8,192 | **54,272** | **42.4%** | 19,169 | 15.0% |

三条容易被忽略的结论：

1. **`0.8` 只是上限，真正生效的常是 `W − O − 65536`。** 窗口越小、输出预留越大，触发越早——128K 窗口模型在 **42%** 就开压；1M 窗口 256K 输出的模型在 **68%** 就开压。所谓「80% 触发」只在大窗口、小输出时才成立。
2. **本机最常见的 262K 模型实际是 75% 触发。** `0.8 × 262144 = 209,715`，而 `262,144 − 0 − 65,536 = 196,608`，取小者 ⇒ 触发线被 headroom 压到 **75%**，与实测中位 197,446 完全吻合。想让它在 80% 触发，`headroomTokens` 必须 **≤ 52,428**（= 0.2W）。
3. **`0.16` 是「窗口的比例」，不是「消息条数」。** 本机 `W=262144` 且无输出预留 ⇒ 保留 41,943 tokens；实测压后下一条请求 prompt 平均 **72,015 tokens（27.5% W）**，最少 55,371、最多 131,206——保留预算是「至少留这么多」，不是「最多留这么多」（工具对对齐会再加长）。

### 3.4 实测横截面（121 次成功压缩）

| 指标 | 值 |
|---|---|
| 触发点 `totalTokens / thresholdTokens` | 中位 **1.00**，p25 1.00，p75 1.01，max 3.67 |
| `W=262144, O=0` 触发点绝对值 | 平均 **199,302**（76.0% W），中位 197,446 |
| 被遮蔽量（启发式计价） | 平均 **118,666 tokens**，min 24,510，max 593,273 |
| 被遮蔽 surface 节点数 | 平均 **240 个**，min 46，max 1,248 |
| 压后下一条请求 prompt（W=262144） | 平均 **72,015**，min 55,371，max 131,206 |
| 实际降幅 ÷ 启发式估算 | 中位 **1.18×**，平均 1.25×，max 3.03× |

**关于「每 token 4 字符」的低估，要分两层说**（2026-10-28 同轮复算修正）：

- **纯文本会话里它没有偏**：把「真实 prompt（input + cacheRead + cacheWrite）÷ 按 4 字符算的静态估算」在 158 个会话首次请求上做校准，中位 **1.14**、p25 1.09、p75 1.16 —— 基本就是 role/block 结构开销那点差额，不是量级错。
- **偏的是中文**：本机这批会话的字符统计里 CJK 占比低到判不出「中文主导」样本，所以上面那条 1.14 主要是英文 + 代码。中文按 4 字符/token 会低估 3–4 倍，这是 README 自己写明的已知限制，但**本机样本没能证实它发生过**。
- 因此上文 1.18–3.03× 的「真实降幅 ÷ shadowedTokenCount」不能全记在 tokenizer 头上：被遮蔽的 `assistant/message` 里**推理文本占 66%、工具调用参数占 30%、可见正文只有 4%**，而推理块在压缩后是被整体丢弃的——降幅超过估算，主要是「估算口径和实际丢弃口径不一致」，不是单纯分词误差。

**上下文构成（31 次压缩时刻的实测）**：工具结果 **40%**、assistant 消息 **56%**、user 消息仅 **3%**。也就是说一次压缩压掉的绝大部分是「思考 + 工具输出」，用户原话只占极小一块——这与下文 retention 只按 token 切、不区分角色的设计直接相关。

---

## 4. 保留哪些：选区算法（`region.ts` · `selectCompactableRange`）

```js
function selectCompactableRange(session, measurement, retainTokens) {
  const pricedNodes = measurement.nodes;          // 当前表层，位置序
  const surfaceNodes = session.surface.nodes;
  // ① 表层一致性校验：meter 的 nodes 必须与 session.surface 逐位相等，否则抛错
  const firstIdx = systemHead(session, surfaceNodes[0]) === undefined ? 0 : 1;
  // ② 从尾部按 token 累加，直到 >= retainTokens
  let accumulated = 0, keepFromIdx = pricedNodes.length;
  for (let i = pricedNodes.length - 1; i >= 0; i -= 1) {
    accumulated += pricedNodes[i].tokens;
    keepFromIdx = i;
    if (accumulated >= retainTokens) break;
  }
  if (keepFromIdx <= firstIdx) return null;        // 没得压
  // ③ 向前对齐：不切开 assistant 的 tool-call / tool-result 配对
  while (keepFromIdx > firstIdx) {
    if (toolPairingBalancedBefore(session, surfaceNodes[keepFromIdx])) break;
    keepFromIdx -= 1;
  }
  if (keepFromIdx <= firstIdx) return null;
  return { start: surfaceNodes[firstIdx], end: surfaceNodes[keepFromIdx - 1] };
}
```

四条硬边界：

1. **系统提示词永不进压缩区。** 若 surface 节点 0 是 `system/message`，起点从位置 1 开始。历史中途被「prompt 更新」追加的 `system/message` 属于普通历史，**可以**被遮（agent loop 投影随后会用当前提示取代节点 0）。
2. **保留段只多不少。** 累加是「跨过预算就停」，所以被保留的尾部 token 必然 **≥ retainTokens**；之后的对齐回退又只让保留段更长。想要精确等于预算做不到。
3. **工具对不可切。** `toolPairingBalancedBefore` 保证切点前没有未应答的 assistant tool-call；不满足就继续向前退一格。代价 = 保留段可能明显超预算。
4. **不可分单元切不了。** 单条超大 assistant 消息或不可剪的 tool 结果整体是原子单位，压缩救不了它；只能靠 pruner 先削文本主体。

手动路径 `owner: null` 用 `stability: "selected-span"`（只要求选区自身不变，压缩期间新建的上下文可以并存）；自动路径用 `"whole-surface"`（要求整个表层与测量时逐位相同，否则 `SurfaceChangedError`）。

---

## 5. 压缩多少：被压掉的是「总预算 − 保留段」

没有独立的压缩比例参数。实际压缩量 = 表层总量 − 保留段（− 系统提示词 − 工具 schema，这两部分永远在）。

实测一条链（会话 `session-25e334d0`，W=262144、O=0、阈值 196,608、保留 41,943，第 5 轮触发）：

```
触发时上一请求实测 totalTokens = 206,178（78.7% W，1.05 × 阈值）
压缩前表层：192 个 surface 节点，启发式总量 144,188
从尾按 token 累加止于位置 135 ⇒ 保留 57 个节点 / 42,891（预算 + 跨线那一个节点）
压缩区 = 位置 1..134（跳过位置 0 的系统提示）⇒ 132 个节点（日志 shadowedSeqs 实测值）
落盘：compaction/summary 记 shadowedRange = {start: 8, end: 395}、shadowedTokenCount = 99,873
压后表层：59 个节点 = 1 系统 + 1 摘要行 + 57 保留
压后下一条请求实测 prompt = 83,073；真实降幅 206,178 − 83,073 = 123,105（比启发式估算的 99,873 高 23%）
```

> 132 与 134 的差额来自我对 `surfaceOp` 的独立复算：pruner 的 `compaction/prune` 替换与 image-offload 我不逐一建模，故复算值只用来解释「保留段怎么切」，**节点数以日志里的 `shadowedSeqs.length` 为准**。

---

## 6. 最终放在哪里

### 6.1 落盘位置

`~/.dsh/sessions/<workspace-slug>/<session-id>/session.v4.jsonl.zstd`（zstd **多帧**拼接，每帧一段 JSONL；Windows 下本机 166 个会话全部如此）。压缩事件与普通事件同流：

```
compaction/start    { compactionId, turn, [sourceCommandId] }          ← 仅日志 = 锁
compaction/summary  { compactionId, summary[], rawOutput, llmStreamCall,
                      shadowedRange{start,end}, shadowedSeqs[], shadowedTokenCount,
                      provider, model, maxTokens, usage }             ← 仅日志
user/message        { content: [前言+<compacted-summary>, …摘要…, </compacted-summary>],
                      source: { kind: "compact-checkpoint", compactionId },
                      surfaceOp: { op: "replace", startSeq, endSeq },
                      sourceEventSeqs: [start, summary, …被遮全部] }   ← 唯一的表层变更
compaction/end      { compactionId, turn, [error] }                    ← 仅日志 = 解锁
```

- 展平后的表层（`deriveMessages()`）= 系统提示 + **一条 user 角色的摘要消息** + 保留的近期节点。原始事件全在日志里，删不掉也查得到 ⇒ 回放确定性。
- 崩溃在 `start` 与 `end` 之间 ⇒ 留下**未匹配的 start = 有意保留的 busy 信号**，下一次操作报 `busy`；早于最新 `session/end-seed` 的陈旧 start 不阻塞。
- 摘要原文同时留在 `compaction/summary.summary`（UI 展开「上下文已压缩」时读的就是它）。
- 前端展示：`CompactionItem` 组件，一行 `已压缩 {items} 条历史记录（约 {tokens} tokens）`，可展开看摘要；`items` = `shadowedSeqs.length`。

### 6.2 摘要请求本身

一次独立 `ctx.llm.stream()`，`purpose: "compaction"`，`maxTokens = 65536`，**目标模型 = 配置的 summarizationProvider/Model → 最近一次已路由目标 → AgentOptions 兜底**（本机日志里 `model` 字段与主对话模型相同）。

前缀复用（省 KV cache）：

```
messages = [ surface 节点0 的 system 提示, 被遮蔽区的全部消息（含其中夹杂的 system/message）,
             最后一条 user = COMPACTION_INSTRUCTION ]
tools    = 上一次请求 header 里的工具 schema
```

`COMPACTION_INSTRUCTION` 是固定 8 段 Markdown 骨架（Primary Request and Intent / Key Technical Concepts / Files and Code / Errors and Fixes / Pending Jobs / Current Work / Next Step / Critical Context），并要求「若已有 `<compacted-summary>` 块，视为旧检查点，只合并不照抄」。

替换消息的前言固定为：

```
This is an automatically generated checkpoint condensing an earlier span of the conversation
to free up context. Treat the captured context as established background and build on it
without restating it. Continue the task directly from the messages that follow, without
acknowledging this checkpoint.
```

### 6.3 三道质量闸

| 闸 | 规则 | 失败后果 |
|---|---|---|
| 摘要必须更小 | `estimateMessage(checkpoint) >= shadowedRouteTokenCount` ⇒ 抛错 | 不提交，表层不变 |
| 只收文本 | 摘要含 image 块 ⇒ `UNSUPPORTED_CONTENT` | 同上 |
| 不许截断 | finish = `max-tokens` ⇒ "summarization truncated at the token cap" | 同上（推理 token 吃满 65536 也算失败）|

摘要失败时：自动路径**保留最新持久表层继续跑**（记 warning，带着超预算历史发请求）；若 pruner 已落过剪枝，则从剪枝后的表层继续。手动路径按 §2.3 的 code 报错。

---

## 7. 可以怎么调（本机当前全默认）

改 `~/.dsh/profiles/<profile>/cordis.patch.yml`：

```yaml
- id: compaction-basic
  name: "@deepseek-ai/dsh-compaction-basic"
  config:
    thresholdRatio: 0.8          # 触发 = min(0.8W, W−O−headroom)
    headroomTokens: 65536        # 小窗口想晚点压就调小它
    retainRatio: 0.16            # 与 retainTokens 互斥
    # retainTokens: 41943
    maxTokens: 65536             # 摘要输出上限（含推理 token）
    compactionRetries: 1         # 首次压缩后仍未过线时的额外尝试
    maxOverflowRetries: 1        # 0 = 关掉溢出恢复
    auto: true                   # false = 只剩 /compact 手动
    modelPolicies:               # 按 provider/model 精确覆盖，字段同上
      - provider: mer
        model: deepseek/deepseek-v4.1-flash-1017
        thresholdRatio: 0.7
        retainTokens: 2048

- id: tool-result-pruner
  name: "@deepseek-ai/dsh-compaction-tool-result-pruner"
  config:
    thresholdChars: 8192
    headChars: 4096
    tailChars: 1024
```

UI 侧**没有任何压缩设置项**（settings 包里没有该键；只有聊天流里的「上下文已压缩」一行）。所有调参只能改 profile 的 patch yml 后重启。

---

## 8. 与 MineChat 自己那套的区别（对照，避免概念串味）

| 维度 | DSH compaction-basic | MineChat（`design/docs/上下文压缩实现.md`）|
|---|---|---|
| 尺子 | `ctx.tokenMeter`，每 token 4 字符，CJK 低估 | `CompressionBudget`：CJK ≈ 1 字/token、其余 4 字符/token |
| 触发 | `min(0.8W, W−O−65536)`；每 step 查一次 | 用户可设 `compress_trigger_percent` × 聊天模型窗口；四道门禁 |
| 保留 | `retainRatio`（默认 16%）× (W−O)，token 累加 + 工具对对齐 | `compress_keep_percent`，同样「按 token 累加、无保留 N 条」 |
| 压缩量 | 无参数，压到只剩保留段 | 摘要目标 `SUMMARY_TARGET_TOKENS` 参与，压后估算须 ≤ 触发线 |
| 落点 | 日志事件 + `surfaceOp: replace` 的一条 user 消息 | 摘要**真实消息行** + 折叠缝 + `foldedToId` 接缝 |
| 入口 | `/compact` 命令（无参数）+ 自动 | 手动 `compressNow` / 自动 `forSend`，共用一份实现只差 `Trigger` |
| 可否分段 | 否，单次摘要 | 是，256 块 / 并发 4 / 多块融合（`FUSION_PROMPT_TEMPLATE`）|

两者**没有共享代码**，MineChat 的压缩是独立实现；本文档只描述 DSH 侧行为。

---

## 9. 已知边界（代码里写死的限制）

1. **系统提示词 / 工具 schema / 会话前缀永远压不掉**——压缩只作用于「派生出来的历史」，不是 envelope。工具多的 agent（本机 32 个工具 ≈ 7,364 启发式 token）有一块固定地板。
2. **不可分单元压不动**——单条超大非工具节点，或剪枝后仍超预算的工具单元，压缩无法拆。
3. **只压 `surface`**——被替换掉的旧事件仍在日志里占磁盘，压缩不减日志体积。
4. **压力检查有粒度**——只在 step 边界，单步内暴涨只能在下一步补压；实测最坏一次到 3.67× 阈值才被发现。
5. **每 token 4 字符是近似**——CJK 与 JSON schema 一律低估；实测真实降幅是估算的 1.18–3.03 倍。
6. **`compactRegion` 要求有未结束的轮次**——在完全关闭的会话上手动调用会抛 "no open turn"（`/compact` 走的 `compactNow` 不受此限）。
7. **`/compact` 不排队**——有轮次在跑就 `busy`；期间提交的提示词会排队等压缩结束才发。
8. **摘要是一次额外模型调用**——每次压缩付一次 `maxTokens ≤ 65536` 的钱；`compactionRetries` / `maxOverflowRetries` 可能付多次。

---

## 10. 取证索引

| 结论 | 出处 |
|---|---|
| 阈值/保留公式 | `dsh-compaction-basic/lib/index.js` L125–148（`resolveCompactSpec`）、L60–88（`resolveConfig`）|
| 压力触发 | 同上 L840–853（`agent/pre-step`）、L915–962（`compactIfNeeded`）|
| 溢出恢复 | 同上 L862–888 |
| 手动压缩 | 同上 L986–1012（`compactNow`）+ `dsh-command-compact/lib/index.js` L50–74 |
| 选区算法 | 同上 L411–434（`selectCompactableRange`）|
| 事务与落点 | 同上 L451–523、L629–676 |
| 摘要请求与指令 | 同上 L244–339 |
| 质量闸 | 同上 L597–607、L372–375、L359–370 |
| 尺子 | `dsh-token-meter/lib/types/estimate.js`（`CHARS_PER_TOKEN = 4`、`BLOCK_OVERHEAD = 4`、`ROLE_OVERHEAD = 4`）|
| 剪枝默认值 | `dsh-compaction-tool-result-pruner/lib/index.js` L9–15 |
| 挂载顺序与 pruner 配置 | `dsh-base/cordis.patch.yml` L349–358、L424–436 |
| 实测样本 | 本机 `~/.dsh/sessions/**` 共 166 会话、129 次 `compaction/start`、121 次成功压缩 |

---

## 11. 横向对比：别人怎么做的（2026-10-28 联网取证）

口径统一成五项：**触发线 / 保留量 / 机械层 / 摘要层 / 防抖**。

### 11.1 六家一览

| | 触发线 | 保留量 | 机械层（不调模型） | 摘要层 | 防抖 |
|---|---|---|---|---|---|
| **DSH（本机）** | `min(0.8W, W−O−65536)` | `0.16(W−O)` token | 工具结果 pruner（8192 字符 → 头 4096 + 尾 1024）；spill 50000 字节 | 单次 8 段摘要，复用前缀 | 无 |
| **Claude Code** | 有效窗口 **−13K**；85% 警告 / 95% 强制 | 最近 5 个文件 + skill 25K | **三层**：ToolResultBudget → snipCompact → microcompact（清 8 类工具结果）→ contextCollapse；**前四层都不调模型** | 第 5 层 fork 子代理写 9 段摘要 | 413 恢复链：先 collapse drain，再 reactive compact，失败后**禁止跑 stop hook**（防死循环） |
| **Codex** | `W × 90%`（配置只能调小，取 min）；另有 `body_after_prefix` 双口径 | 最近真实 user 消息 **20K** token | 工具输出 `tool_output_token_limit`；图片计入预算 | 远端不透明压缩 或 本地摘要 | 可配置 `model_auto_compact_token_limit` 提前触发 |
| **OpenCode** | `input − reserved`（reserved = min(20K, maxOutput)，maxOutput 封顶 32K） | `usable × 50%`，封顶 32K | — | 8 段摘要 + Lite 模式（`tailTurns=0`） | `MAX_AUTO_COMPACT` 上限 |
| **Pi** | `contextTokens > W − 16384` | `keepRecentTokens = 20000` | — | 6 段摘要；**跨压缩累积文件账本**（readFiles/modifiedFiles）；迭代合并旧摘要 | — |
| **OpenHands** | `max_tokens` 与 `effective_max_input_tokens` 取小 | `max_size = 240` **事件数**（不是 token）+ `keep_first = 2` | — | LLM 摘要（system+user 两条消息） | HARD/SOFT 两级需求；`minimum_progress = 0.1`；`hard_context_reset` 重试 5 次、每次把预算 ×0.8 |
| **Hermes** | `effective_window × 50%`，下限保护，**封顶 85%** | — | — | — | **四道断路器**：冷却 / 结构性退避 / 连续 2 次无效即跳闸 / 区分「无内容可压」与「真失败」 |

### 11.2 四个可直接借的结论

1. **机械层必须先跑，而且要在阈值判断之前跑。** Claude Code 的四层机械压缩全部前置、全部零模型调用；DSH 有同样的 pruner，但**只在越过阈值之后才跑**（`compactIfNeeded` 第 7 步）。本机实测：**129 次压缩里有 38 次（29%）同一步内确实跑过 pruner，平均只腾出 12,892 启发式 token，仍然越线**；把这 38 次里本可救回的算下来是 22 次（17%）——即**约六分之一的摘要调用本来可以省掉**。如果把 pruner 移到检查前、并让「剪完仍越线」也照常走摘要，收益上限就是这个量级。
2. **阈值应该按「有效窗口」算，而不是按原始窗口 × 固定比例。** Codex 用 90% 但配了 `body_after_prefix`（只算前缀之后的新增）；OpenCode 用 `input − reserved`；Pi 用 `W − 16384`；Hermes 用 50% 再封 85%。**没有一家用「纯比例 × 原始窗口」**——那正是 DSH 在 128K 窗口上提前到 42% 触发的原因。DSH 的 `W − O − 65536` 结构其实更接近 Codex/OpenCode 的思路，问题只在 `65536` 这个常量对中小窗口太粗。
3. **保留量普遍有「下限 + 上限」双夹。** OpenCode 是 `usable×50%` 且封顶 32K；Codex 是 20K；Pi 是 20K。DSH 只有比例（262K 窗口下 41,943），**没有上限也没有下限**——窗口 1M 时保留 154,880，是 Codex 的 7.7 倍。实测压后 prompt 中位只占窗口 **26.9%**（p90 31.4%），说明比例制在中小窗口上还算合理；真正缺的是**大窗口上的封顶**。
4. **摘要失败要有断路器。** Hermes 的「连续 2 次无效即停」和 Claude Code 的「413 恢复失败后禁止跑 stop hook」都在防同一件事：压缩 → 失败 → 重试 → 再失败的死循环烧钱。DSH 只有 `compactionRetries: 1` / `maxOverflowRetries: 1` 两个次数上限，**没有跨轮记忆**——本机 112 个含压缩的轮次里有 13 个（12%）同轮压了 2 次以上，其中一个轮次压了 3 次、每次都在 197K 附近重新触发。

### 11.3 一个反直觉的点：压缩本身也在吃上下文

Codex 2026-08 的生产事故值得单独记：**压缩时旧图片不清，压完还是很大，几分钟后又触发一次**，被官方负责人承认是额度消耗过快的原因之一，0.150.1 才修复。

DSH 在本机没有这个问题（`image-offload` 独立处理图片），但有一个同构现象：**多份检查点可以叠在表层上**。本机 30 个含检查点的会话里，平均 1 份留在表层、最多 3 份、合计 8,668 token——占 262K 窗口的 3.3%，不算严重，但它是「压了又压」时无人清理的残留。

### 11.4 DSH 相对别人的真实短板（按影响排序）

| # | 短板 | 依据 | 代价 |
|---|---|---|---|
| 1 | pruner 位置太晚 | 29% 的压缩前刚剪过、仍越线 | 约 17% 的摘要调用可省 |
| 2 | `headroomTokens = 65536` 对小窗口是硬伤 | 128K 窗口 ⇒ 42% 触发 | 小窗口模型被过早压缩，每次都压 |
| 3 | 无「保留上限」 | 1M 窗口保留 154,880 | 大窗口压完还剩很多，容易再触发 |
| 4 | 无失败断路器 | 同轮压 3 次实例存在 | 反复付费 |
| 5 | 保留按 token 切、不看角色 | user 消息仅占上下文 3% | 用户原话可能被压进摘要（Claude Code / Codex 都显式保 user 消息）|

反过来，DSH 有两处是别人没有的：**摘要请求复用会话前缀**（本机 cache 命中率实测 **87.9%**，即每次摘要调用平均只有 14,946 token 是新付钱的输入）和**表层 `replace` + 日志留全量**（可确定性回放，Claude Code 的 folding 是「读时投影」不落库）。这两条不该为了对齐别人而改掉。

---

## 12. 推荐的平衡点（可直接写进 profile 配置）

### 12.1 原则

三条，全部来自上文的实测而非喜好：

1. **机械优先、且前置**：能靠 pruner 削掉的，不该付摘要的钱。本机 29% 的压缩在触发前刚剪过，其中约 17% 本可不必摘要。
2. **余量随窗口缩放，不用常量**：65536 在 1M 窗口是 6.5%（无害），在 128K 窗口是 50%（致命——42% 就触发，等于把窗口腰斩）。
3. **保留量上下都要夹**：只有比例时，小窗口保留不足（32K 窗口只留 5,120）、大窗口保留过剩（1M 留 154,880，是 Codex 的 7.7 倍）。

### 12.2 建议参数

```yaml
- id: compaction-basic
  name: "@deepseek-ai/dsh-compaction-basic"
  config:
    thresholdRatio: 0.8
    headroomTokens: 16384        # 65536 → 16384：小窗口不再被腰斩
    retainRatio: 0.16            # 保持比例制（随窗口缩放，中小窗口已够用）
    maxTokens: 16384             # 摘要输出上限，随 headroom 一起降
    compactionRetries: 1
    maxOverflowRetries: 1
    auto: true
    modelPolicies:               # 只给大窗口封顶保留量
      - provider: mer
        model: deepseek/deepseek-v4.1-flash-1017
        retainTokens: 80000      # 1M 窗口：154,880 → 80,000
      - provider: mistral
        model: zai-glm-5-3
        retainTokens: 80000      # 1M 窗口同上

- id: tool-result-pruner
  name: "@deepseek-ai/dsh-compaction-tool-result-pruner"
  config:
    thresholdChars: 4096         # 8192 → 4096：更早削掉大块工具输出
    headChars: 2048
    tailChars: 512
```

**为什么保留量要用 `modelPolicies` 而不是全局 `retainTokens`**：`retainTokens` 与 `retainRatio` 互斥，且**必须小于解析出的阈值**——全局写死 80,000 会在 32K 窗口上解析出阈值 15,616，直接让插件**加载期报错**（`must be less than threshold tokens`）。比例制在小窗口安全（16% 恒小于 80% 阈值），只有大窗口需要封顶，所以封顶必须落在逐模型的 `modelPolicies` 里。

### 12.3 三种窗口下的效果对比

| W | O | 现在触发（%W） | 调后触发（%W） | 现在保留 | 调后保留 |
|---|---|---|---|---|---|
| 32,000 | 0 | **-33,536（永不可用）** | 15,616（49%） | 5,120 | 5,120 |
| 64,000 | 0 | **-1,536（永不可用）** | 47,616（74%） | 10,240 | 10,240 |
| 128,000 | 8,192 | **54,272（42%，过早）** | 102,400（80%） | 19,169 | 19,169 |
| 262,144 | 0 | 196,608（75%） | 209,715（80%） | 41,943 | 41,943 |
| 262,144 | 32,000 | 164,608（63%） | 209,715（80%） | 36,823 | 36,823 |
| 1,000,000 | 32,000 | 800,000（80%） | 800,000（80%） | **154,880** | **80,000** |
| 2,000,000 | 64,000 | 1,600,000（80%） | 1,600,000（80%） | **309,760** | **80,000** |

关键改善全在**中小窗口**：`W ≤ 65,536 + O` 的模型现在是「阈值算成负数 ⇒ 压力路径直接抛配置错误、只能靠溢出恢复」，调后能正常提前触发；128K 窗口从 42% 拉回 80%。本机实测单步 prompt 增幅 p99 = 11,461、p999 = 28,031、max = 64,820，**16,384 的余量覆盖到 p99 以上**，不会因为余量变小而更容易撞墙。

### 12.4 不建议动的三处

| 不动 | 为什么 |
|---|---|
| `thresholdRatio: 0.8` | 实测 93% 的压缩落在阈值 0.99–1.05 区间，说明这个比例本身是准的；问题在 headroom 不在 ratio |
| 摘要复用前缀 | cache 命中 87.9%，每次摘要只有 ~15K 新输入；改成 OpenHands 那种「system+user 独立请求」会丢掉全部命中 |
| 表层 `replace` + 全量日志 | 可确定性回放是 DSH 相对 Claude Code folding 的优势，不该为了省日志去换 |

### 12.5 还有两处要改代码，配置改不了

1. **pruner 前置**：把 `pruneSession()` 从「越线之后」移到「判定之前」（`compactIfNeeded` 第 6 步与第 7 步之间交换），并对「剪完仍越线」照常摘要。这是唯一能拿到那 17% 收益的改法。
2. **失败断路器**：加一个「同轮连续 2 次压缩后仍越线 ⇒ 本轮不再尝试」的状态位（Hermes `_tripped` 同款），避免本机出现过的同轮 3 连压。

两处都在 `dsh-compaction-basic` 内部，改的是解包后的 `lib/index.js`（或等待上游），不属于 MineChat 仓库范围——本文档只记录结论。

---

## 13. 一句话总结

DSH 的压缩**策略结构是对的**（可配置阈值 + 保留预算 + 机械预处理 + 前缀复用），比 Claude Code 的硬编码 `−13K` 更可调；真正的问题集中在三个常量和一处顺序：**`headroomTokens = 65536` 对中小窗口过粗（128K 窗口被拉低到 42% 触发，≤64K 窗口直接算成负数不可用）、大窗口保留量无上限、pruner 跑晚了、失败没有断路器**。前三项改配置即可，第四项要动代码。
