# 分层自适应 Run 气泡重构方案（独立重评与全量蓝图）

> 日期：2026-11-26。状态：**深度重评与架构重制交付（待用户拍板定案后施工，未动业务代码、未触碰真机 UI）**。
> 配套实证库：[分层重构研究证据库.md](分层重构研究证据库.md)（实核 **9 个开源/生产项目源码**、**16 篇同行评审学术论文**、**70 篇独立官方文档〔全部 HTTP 200 校验〕**）。
> 关联档案：原 `UI交互展示统一/` 六份文稿与本目录另一份 [方案.md](方案.md) 均原样保留，供用户同台比对裁决。

---

## §1 目标与拍板：直答核心架构四问（D1–D8）

### 1.1 为什么昨日「万物皆顶层 `ChatRow` Item」方案今天落地即崩？

昨日方案犯了典型的**跨层抽象倒置错误**：为了解决极端场景（31 个展开工具 + 数万字流式正文）的虚拟化问题，把 99% 日常场景赖以成立的**「物理气泡容器」彻底炸碎**，将每一段正文、每一个列表项、每一条思考、每一个工具、甚至头部和底栏全部拆成顶层 `LazyColumn` 的兄弟 Item（`FlatMessageRow`）。

在 Jetpack Compose 的渲染树模型（官方文档 [D02](分层重构研究证据库.md)、[D06](分层重构研究证据库.md)、[D10](分层重构研究证据库.md)、[D48](分层重构研究证据库.md)、[D50](分层重构研究证据库.md)）中，一旦一个视觉气泡被拆成 $K$ 个互不隶属的顶层兄弟 Item，**四大基础不变量同时断裂**：

1. **物理容器与材质不变量断裂**：兄弟 Item 没有共同父 `LayoutNode` 与 `RenderNode`。为了「假装它们还是一个气泡」，被迫在列表背面手搓 `TimelineSurfaceLayer` + `SharedSurfaceBackdrop`（近 800 行），每帧读取 `LazyListLayoutInfo.visibleItemsInfo` 反推合框坐标、拼接 `openTop/openBottom` 圆角。只要遇到 1px 浮点舍入、消息尾间距扣除、内部折叠动画或 Android 16 原生橡皮筋拉伸（`OverscrollEffect` 拉动列表内部 Item 而外部背景层不完全同相形变），立刻出现**裂泡、断框、吃手势、顶边误裁、吞消息间距**。
2. **原生文本选择不变量断裂**：Compose `SelectionContainer` 要求连续挂载的可选文本子树；把段落拆成可被视口回收的独立 Item 后，被迫堆出 `CanonicalMessageSelection` 等 5 个文件（近 1,800 行）去跨行桥接，离屏手柄与缩选依然脆弱。
3. **滚动锚定与生命周期状态爆炸**：1 条回复裂变成几十个动态增删合并的 `ChatRow`，迫使滚动与 Home 恢复层造出 `ChatPageLayout`、`ChatLayoutBridge`、`RowResourceDelivery`、`DocumentReadPositions`（单文件近 17KB）等一整套全局租约回执机器（超 4,000 行）。任何一个块的租约或 `payloadRevision` 稍有偏差，就导致**冷首帧只见思考标题而正文空白**、或列表死锁不追底。
4. **产品视觉与认知层级崩塌**：所有过程节点、工具块、正文段在顶层列表平起平坐（「一点都不区分」），彻底丧失了**「一个完整气泡收纳并一键折叠整次 Run 结果」**的清爽主次感。

---

### 1.2 核心四问正面裁定：整泡单 Item vs 逐节点 Item，高强度下到底谁更强？要不要区分？

用户追问的核心本质是：**「到底是一整个气泡、一整个 Run、一个 Item，还是每进行一个节点就是一个 Item？有没有学术论文支撑？在高强度下哪个更好、哪些更强？一点都不区分直接开始写吗？」**

基于 **16 篇学术论文**（认知渐进披露 [P01, P03, P04, P06, P08] + 布局树失效传播与按需增量计算 [P10, P12, P13, P16]）、**9 个开源项目源码对拍**（特别是 Android Compose 原生仓 [R01 RikkaHub, R02 GPT Mobile] 与 Rust GPUI 原生仓 [R09 Zed] 的正反对照）及 **70 篇官方文档**，结论非常明确——**如果「一点都不区分」地走任何一个极端，都会死**：

| 架构路线 | 顶层列表单位 | 常规强度（≤6 工具 / ≤15KB 正文，占 95%） | **高强度高压（31~100 工具全展开 / 大 JSON·Diff / 50~100KB 流式长文，占 5%）** | 综合裁定 |
|---|---|---|---|---|
| **极端一：万物逐节点顶层 Item + 外部伪底板**<br>*(昨日落地方案；无气泡版参照 Zed [R09])* | 每个工具节点 / 每个 Markdown 块 = 1 个顶层 Item | **极差**。背负伪底板合框、跨行选字桥、全局行回执三座大山，观感破碎、Bug 频发 | 虚拟化吞吐最高（`O(可见节点)`），但**仅在 Zed 这类「无圆角气泡壳、无跨行毛玻璃」的 IDE 扁平日志流中成立**；强套聊天气泡外壳必裂 | **否决（已证伪）** |
| **极端二：不加区分的纯自然高单泡（1 Run = 1 Item + 裸 `Column`）**<br>*(RikkaHub 默认态 [R01] / 另一份未分级整泡草案)* | 1 个完整 Run = 1 个顶层 Item（内部全量平铺 `Column`） | **极佳**。真圆角 `Surface`、真毛玻璃坐标、原生选字、整泡一键折叠、代码极简 | **高压下必撞两堵物理墙**：<br>① **组合与重测墙**（[D10, D37, P12, P13]）：`LazyColumn` 只能整项回收。单泡含 31~100 个展开工具 + 长文时，气泡露头 1px 即全量组合测量数千 `LayoutNode`，流式尾段无隔离时牵连整泡重测；<br>② **GPU 硬件纹理墙**（[D48, D50]，RikkaHub `ChainOfThought.kt:145` 实证注释）：单泡超 8,192~16,384px 若触发离屏层（`Offscreen` / 全高 `RenderNode`），直接掉帧、退化甚至渲染成黑块 | **不可裸用（必须加高强度分级闸！）** |
| **极端三：整泡限高 + 整个气泡变内嵌滚动窗** | 1 个 Run = 1 个固定高 Item，整泡内部滚 | **极差**。满屏小滚动框，同向嵌套滚动抢手势、截断正文阅读与选字 | 虽规避内存峰值，但阅读体验不可接受 | **否决** |
| **★ 本方案拍板：外层恒定单泡 + 泡内按强度三级自适应（Stratified Adaptive `RunBubble`）**<br>*(理论基石：Adapton 按需计算 [P10] + Spineless 布局隔离 [P13] + Sensecape/AGDebugger 多级轨迹折叠 [P06, P08])* | **外层恒定：`1 UserTurn = 1 UserBubble`；`1 AgentRun = 1 RunBubble`** | **L1 常规档直出**：真单 `Surface` + 自然高轻量布局 + 原生单 `SelectionContainer`，零伪底板、零跨行桥、零手势割裂 | **L0 / L2 高压分级卸载（绝不破泡！）**：<br>① **L0 折叠零组合**：整泡收起或过程区收起时，31~100 个工具子树**完全不进入组合**（`O(1)` 摘要行）；<br>② **L2 高密度过程虚拟舱（`steps > 6` 且展开时）**：泡内过程区自动切为**限高 `320.dp` 的内部虚拟化 `LazyColumn` 舱**（+ 一键开「全屏轨迹抽屉」），100 个展开工具仅组合 5~6 个可见项，整泡高度封顶可控；<br>③ **L2 长正文块级冻结与视口裁剪材质**：前序已闭合块 `@Immutable` + `key(blockId)` 零重测，流式仅测活动尾块（`O(tail)`）；严禁整泡 `Offscreen` 纹理，超阈值巨文设显式尾段展开阀 | **唯一兼顾「完整单泡观感/整泡折叠」与「高压极限吞吐」的工程正解** |

---

### 1.3 本方案核心拍板项（D1–D8）

- **D1（外层唯一视觉与列表单元 = 完整 Run 气泡）**：主聊天 `LazyColumn` 只承载两类业务主项——`UserTurnItem`（`UserBubble`）与 `AgentRunItem`（`RunBubble`），外加尾部零布局高度等待指示器。一次完整 Agent Run 产生的思考、工具调用与结果、轮内插话/子代理同轮回执、流程节点进度、最终回复正文、交付物卡片（Deliverable / A2UI / MCP App）及底部操作统计栏，**100% 归口在同一个真实 `RunBubble` 容器之内**，彻底废除 `FlatMessageRow` 与 `TimelineSurfaceLayer` 拼壳架构。
- **D2（双层折叠体系：支持「整泡折叠整个 Run」+「泡内折叠中间过程」）**：
  1. **整泡级折叠（Run-Level Collapse，本次核心诉求）**：`RunBubble` 顶栏自带显式收起/展开控件。点击收起后，整个 Run（含过程、正文、附件、交付物）在同一圆角气泡壳内平滑收拢为**单行 Run 结果胶囊**（展示：`运行状态图标 · 耗时/工具次数 · 正文首句摘要 · 展开箭头`）。用户主动收起后，后续流式输出或运行结束**绝不擅自重开**。
  2. **过程级折叠（Process-Level Collapse，泡内子级）**：当整泡处于展开态时，泡内的「思考 + 工具链 / 流程节点」区域默认折叠为紧凑动态状态条（运行中实时呼吸显示当前思考或正在执行的工具名，结束后定格为 `已思考 Xs · 调用 N 次工具`），正文与交付物直接呈现；点击过程条可在泡内展开查看轨迹。
- **D3（必须按负载强度分级，禁止一刀切裸铺）**：严格执行 **L0（折叠态零组合） / L1（常规直铺：`steps ≤ 6` 且正文 `≤ 40` 块） / L2（高压卸载：`steps > 6` 展开进泡内 `320.dp` 有界虚拟 `LazyColumn` 轨迹舱 + 正文 >40 块/20,000 字尾段折叠安全阀 + 禁整泡离屏纹理）** 三级自适应策略。
- **D4（动静物理分流：99% 静态历史零流式税）**：已完成的历史 `RunBubble` 直接消费后台预编译好的不可变 `RunViewData`，**不创建 `PresentationCursor`、不挂 `StreamBlockEntry`、不参与全局回执对账**；全会话最多只有尾部 **1 个在飞 Run** 挂载轻量 `LiveRunPacer`，结束排空后同 `runKey` 原位定格，零卸载闪烁。
- **D5（补齐持久层 `run_id` 真相，告别下标/邻接盲猜）**：在 `MessageEntity` 与 `ChatMessage` 补齐可空列 `run_id: String?`（预览期 schema bump，动手前依 `AGENTS.md` §0.1 单独预告备份），让普通单段回复、轮内插话续段（`STEER`）、同轮子代理回执（`ReceiptPlacement.SAME_RUN`）及定时/目标唤醒触发消息天然按真实 `run_id` 精确归组；存量无 `run_id` 历史行按单条回复回退为独立 `RunBubble`，绝不错并。
- **D6（原生单泡选字与五种材质回归本源）**：每个 `RunBubble` 拥有真实的父 `Surface`，纯色、噪点、渐变、背景图自然共享气泡局部坐标系，毛玻璃（Haze）按气泡单节点视口裁剪采样；泡内正文区直接由单个原生 `SelectionContainer` 承载跨段落/代码/公式选字（保留源码偏移映射以精确复制原始代码与 LaTeX），整批删除跨行选字桥。
- **D7（保留唯一滚动控制器，砍掉全局行级几何监控）**：保留经过验证的 `MessageScrollController`（`Following / Detached` 两态 + `MessageScrollInput` 真实手势归因 + 24dp/12dp 滞回带）；删除 17KB 的全表每行字符坐标追踪器 `DocumentReadPositions` 与 `ChatLayoutBridge`，读位简化为常规 `(runKey, bubbleOffsetPx)` + 离场/旋转前按需采样的单点 `(runKey, partKey, s1Offset)`。
- **D8（代码大扫除硬指标：净删 ~60 个协调胶水文件）**：保留已千锤百炼的纯 AST 编译器（`document/`）、富内容沙箱（`richcontent/`）与业务叶子卡片（`A2UI` / `MCP App` / `Diff` / `Media`），整批铲除为扁平 `ChatRow` 而生的 ~62 个协调/拼壳/桥接文件，将 `feature/chat/message/` 从 191 文件（18,721 行）收敛至 ~120 文件（~10,500 行）以内。

---

## §2 现状核实：`feature/chat` 三万行解剖与 Run 数据真相

### 2.1 `feature/chat` 322 文件 / 30,897 行真实体积审计

经实测统计当前工作区 `feature/chat/src/main`（不含测试源集）：总计 **322 个 `.kt` 文件、30,897 行**；其中 `message/` 子树占 **191 个文件、18,721 行（占比 60.6%）**。按职责拆解如下：

| 目录 / 子域 | 文件数 | 行数 | 真实性质诊断 | 重构处置策略 |
|---|---:|---:|---|---|
| `message/` 根包（时间线/拼壳/选字桥/读位） | 65 | 5,685 | **重灾区 ①**：含 `FlatMessageRow`、`TimelineSurfaceLayer`、`DocumentReadPositions`、`CanonicalMessageSelection`、`MessageTimeline*` 等大量为「碎行拼单泡」制造的协调状态机 | **重刀清剿**：删去 ~38 个拼壳/跨行选字/全局回执文件，收敛为极简 `RunBubble` + `ConversationTimeline` + `MessageScrollController` |
| `message/presentation/`（行投影/回执租约） | 22 | 2,418 | **重灾区 ②**：`ChatRowProtocol`、`SharedSurfaceBackdrop`、`ChatLayoutBridge`、`ChatPageLayout`、`RowResourceDelivery`、`TimelineRowStructure` 等全围绕顶层碎行设计 | **重刀清剿**：删去 ~18 个行协议与回执桥文件，仅保留纯后台文档缓存/编译调度 `RunDocumentStore`（~350 行） |
| `message/parts/`（工具/思考/A2UI/MCP/媒体卡） | 37 | 3,792 | **核心业务资产**：含 `A2ui*`（5 件）、`McpApp*`（3 件）、`ToolDiff*`（2 件）、`Deliverable*`（2 件）、`Comfy/Video` 媒体卡、思考与工具步骤行 | **保留复用 + 清理外层分页耦合**：拔除 `LocalRowResourceDelivery` / `ExpansionReadiness` 等反向回调污染 |
| `message/parts/richtext/`（块渲染/代码/表格） | 31 | 2,922 | **半资产半历史债**：`MarkdownCodeBlock`（50 行折叠+16 行冻结）、`DocumentBlockRenderer`、`DocumentTableRenderer` 可复用；旧 `FinalMarkdownCache` 等包装冗余 | **收敛精简**：保留块级渲染器与代码/表格组件，清理冗余包装与碎片化状态 |
| `message/document/` + `html/`（AST 编译器） | 14 | 2,197 | **高质量纯算法核心**：纯 JVM AST 直出、HTML 上下文适配与四坐标 `PiecewiseIntervalMap`，已过全部对拍探针 | **完整保留**：解耦页面行切片依赖，作为 `RunBubble` 唯一 Markdown 编译底座 |
| `message/parts/richtext/richcontent/`（WebView/Mermaid） | 22 | 1,707 | **独立沙箱子系统**：Mermaid 离屏快照与受控富内容激活层 | **原样保留**：仅通过标准块接口嵌入 `AnswerSection` |
| `composer/` + `chat/` 根 + `component/` + 其余子包 | 131 | 12,176 | 输入栏（3,348 行）、宿主/会话编排（3,308 行）、抽屉/顶栏/Home 窗（2,591 行）、后台中心（1,148 行）、附件/历史/通知（1,647 行） | **边界理顺**：统一订阅 `RunTimelineSnapshot`，消除 `HomeChatWindow` 与主列表的双套恢复补丁 |

**核心诊断结论**：`message/` 之所以膨胀到近两万行且一碰就坏，根本不是因为业务卡片多，而是因为**把气泡拆成顶层 `ChatRow` 后，用 60 多个状态同步文件（超 7,000 行）去手工缝合本该由 1 个 `Surface` + 1 个 `SelectionContainer` 天然提供的父子容器契约**。

### 2.2 Mio 内核中「一次 Run」与 `ChatMessage` 的真实对应关系（源码实证）

核查 `core:agent`（[ChatGenerationRunner.kt](../../../core/agent/src/main/java/com/mine/mio/core/agent/orchestrate/ChatGenerationRunner.kt)、[SendTurnPipeline.kt](../../../core/agent/src/main/java/com/mine/mio/core/agent/orchestrate/SendTurnPipeline.kt)、[ReceiptDelivery.kt](../../../core/agent/src/main/java/com/mine/mio/core/agent/orchestrate/ReceiptDelivery.kt)）与 `core:flow`（[FlowTurnService.kt](../../../core/flow/src/main/java/com/mine/mio/core/flow/execution/FlowTurnService.kt)）确认，Mio 中一次 Agent Run 落入消息树有且仅有 **4 种确定形态**：

1. **形态 ① · 标准单段多步 Run（占比 >95%）**：
   - 用户发 1 条 `ChatMessage(role = User, source = "user")` → 内核在同一个 `AgentLoop` 内循环执行 `Thinking → Tool 1..31 → Thinking → Text → Deliverable / A2ui / McpApp`，**全部累积在同一个 `parts: List<ChatMessagePart>` 中，最终落库为 1 条 `ChatMessage(role = Assistant, id = replyId)`**。
2. **形态 ② · 轮内插话（`STEER`）或同轮子代理回执（`ReceiptPlacement.SAME_RUN`）续接（`SendTurnPipeline.landInputs:172`）**：
   - 前半段已落库为 `Assistant(replyId_1)` → 插入 `User(inbox_* 或 receipt_*, receiptPlacement = SAME_RUN)` → 在**同一个 `runId`** 内继续生成 `Assistant(replyId_2)`。在旧界面中，这会碎成两三个独立气泡；在 `RunBubble` 模型下，它们共享同一个 `runId`，自然归入同一个 `RunBubble` 按时间序呈现（`段 1 轨迹/输出 → 轮内补充输入标记 → 段 2 轨迹/最终输出`）。
3. **形态 ③ · 非用户自动唤醒 Run（`SCHEDULE / GOAL / JOB / SUBAGENT(NEW_RUN)`）**：
   - `SendTurnPipeline` 先落一条 `ChatMessage(role = User, source = "schedule"|"goal"|"job"|"subagent")` 作为唤醒锚点（原 `EventTriggerCard`），紧随 `Assistant(replyId)`。两者共享同一个 `runId`，唤醒来源直接整合进 `RunBubble` 顶栏来源徽章（如 `⏰ 定时唤醒` / `🎯 目标续跑` / `🤖 子代理回报`），彻底消灭夹在气泡间的突兀独立小卡片与间距错乱！
4. **形态 ④ · 流程编排 Run（`FlowTurnService:107`）**：
   - `FlowExecution(id = runId, replyMessageId = replyId)` 运行 DAG 节点协作，最终落库 1 条 `Assistant(replyId)`。流程节点进度直接作为该 `RunBubble` 过程舱的首段轨迹渲染。

---

## §3 详细实施设计

### 3.1 数据与领域契约：`run_id` 显式归属与 `ConversationItem` 投影

#### 1. 持久层最小干净补齐（`MessageEntity.run_id`）
- 在 `MessageEntity`（`core:database`）新增 `@ColumnInfo(name = "run_id") val runId: String? = null` 并加复合索引 `Index(value = ["session_id", "run_id"])`；同步透传至 `core:model` 的 `ChatMessage.runId: String? = null` 与 `MessageRepository.appendUser / appendAssistant / regenerate`。
- `TurnPipelines` / `SendTurnPipeline` / `FlowTurnService` 执行时携带内核分配的 `runId: String`，将该次 Run 写入的触发锚行、轮内 `SAME_RUN` 续接行及 `Assistant` 回复行统一盖上同一个 `runId`。
- **重生成（Regenerate）与多版本（Swipe）兼容**：重新生成是针对某次回复分支发起的新 Run，新版本拥有新 `runId`，但在消息树上仍共享 `swipeGroupId`；`RunBubble` 底栏的 `< 2/3 >` 版本切换直接按锚定消息的 `swipeGroupId` 切换选中分支，切换后展示对应分支的完整 `RunBubble`，树语义零破坏。
- **无 `run_id` 历史兼容规则**：若后续采用非清库回读（或导入外部旧会话），`runId == null` 时仅将紧邻的 `User(source != USER)` 触发行与其直接子 `Assistant` 归为一泡，其余每条 `Assistant` 独立成泡，绝不跨轮臆测合并。

#### 2. 会话主列表唯一数据模型（`ConversationItem`）

```kotlin
@Immutable
internal sealed interface ConversationItem {
    val itemKey: String

    @Immutable
    data class UserTurn(
        override val itemKey: String,          // "user:${message.id}"
        val message: ChatMessage,
        val document: ChatDocument?,           // 后台预编译 AST 文档（≤4000 字单泡自适应宽）
        val versions: List<String>?,
    ) : ConversationItem

    @Immutable
    data class AgentRun(
        override val itemKey: String,          // "run:$effectiveRunId"（流式→终态恒定不变！）
        val runId: String,
        val triggerMessage: ChatMessage?,      // 非 USER 唤醒源（定时/目标/子代理回报）触发信息
        val segments: List<RunSegment>,        // 通常 1 段；含轮内 STEER / SAME_RUN 回执时为多段有序序列
        val phase: RunLifecyclePhase,          // QUEUED / THINKING / TOOLING / STREAMING / COMPLETED / FAILED / INTERRUPTED
        val flowExecution: FlowExecution?,     // FLOW 模式节点轨迹
        val summary: RunSummaryMeta,           // 预计算的耗时、工具总数、交付物数、首行纯文本摘要（供整泡折叠态 O(1) 渲染）
        val primaryAssistant: ChatMessage,     // 承载版本切换、复制全文、TTS 朗读、Token 统计的终局主消息
        val versions: List<String>?,
        val isLive: Boolean,
    ) : ConversationItem
}
```

---

### 3.2 `RunBubble` 组件树与双层折叠交互设计

```text
LazyColumn (key = item.itemKey, contentType = USER_TURN | AGENT_RUN | TAIL_WAITING)
 ├── UserBubble (真实单 Surface · 自适应自然宽度 · 四角圆角)
 └── RunBubble (真实单 Surface · 全宽圆角容器 · 拥有纯色/颗粒/渐变/图片/Glass 完整局部坐标)
      ├── 1. RunTopHeader（头像 + 模型名/时间 + 唤醒源徽章 + 右侧「整泡收起/展开」胶囊按钮）
      │
      ├── [分支 A：整泡已收起（runCollapsed = true）]
      │    └── RunCollapsedSummaryStrip
      │         └── "[状态点] 已完成 · 31 次工具 · 12.4s ｜ 这里显示最终结论首行摘要…"（零正文/工具组合开销！）
      │
      └── [分支 B：整泡展开（runCollapsed = false，默认态）]
           ├── 2. TrajectoryPod（过程轨迹舱：存在思考 / 工具 / 流程 / 轮内插话时显示）
           │    ├── ProcessFoldBar（默认收起：运行中脉冲展示「正在调用 web_search…」；完成后「已思考 4.5s · 31 次工具 ▸」）
           │    └── [processExpanded = true 时按强度自动换挡]：
           │         ├── L1 常规档（steps.size ≤ 6）：Column 平铺各 ThinkingStep / ToolStep（自然高度缓动展开）
           │         └── L2 高压档（steps.size > 6）：BoundedTrajectoryLazyBox（heightIn(max = 320.dp) 内部 LazyColumn
           │                                          + 顶部「全屏查看完整 31 步轨迹」按钮，单帧仅组合 ~5 个可见步骤！）
           │
           ├── 3. AnswerSection（终局回复区：单原生 SelectionContainer 包裹）
           │    ├── 不可变 DocumentBlock 序列（key = block.blockId；前序已闭合块 Strong Skipping 零重测）
           │    └── [超长安全阀：blocks.size > 40 或 chars > 20,000 且未点展开全文时] → 底部内嵌「展开剩余全文（N 段）」条
           │
           ├── 4. DeliverablesAndAppsSection（生成图 / 视频卡 / A2UI 交互卡 / MCP App 入口卡 / Deliverable 文件条）
           │
           └── 5. RunFooterChrome（流式期隐藏，终态 220ms 滑入：复制/重试/朗读/分支切换 + Token 统计行）
```

#### 双层折叠铁律（严守用户意图唯一所有权，对齐 CHI 2019 [P01] 与 Mixed-Initiative [P02]）：
1. **整泡折叠（`runCollapsed`）归用户显式点击所有**：新发起的 Run 默认展开（`runCollapsed = false`）；一旦用户点击右上角收起整个 Run，哪怕后台仍在跑第 15~31 个工具或正在流式吐字，**气泡保持收起态**，仅实时刷新 `RunCollapsedSummaryStrip` 上的状态文字（如 `正在调用 bash (18/31)…` → `已完成 · 31 次工具`），同时停止泡内 Markdown 显现动画与富内容预热（Adapton 按需计算 [P10]）。
2. **过程舱折叠（`processExpanded`）独立记忆**：整泡收起再重新展开时，保留用户此前对过程舱的开合选择；各折叠状态以 `sessionId` 为作用域保存在轻量内存/Saveable 映射（仅存 `runId -> Boolean` 位图，绝不把 JSON 或正文塞进 `Bundle` [D07]）。

---

### 3.3 高强度场景专项攻坚设计（「为什么在高强度下这套架构既不裂泡也不掉帧」）

针对高强度压力场景（**单 Run 31~100 个工具全展开、工具返回百 KB JSON/Diff、单篇 50KB 流式 Markdown、开启毛玻璃 Glass 材质、100 轮长会话快速飞滑**），逐项给出物理机制级保障：

1. **高压防线 ① · 31~100 工具全展开：`BoundedTrajectoryLazyBox` 泡内虚拟舱**
   - 当 `steps.size > 6`（阈值具名常量 `TrajectoryVirtualizeThreshold = 6`）且 `processExpanded == true` 时，过程区不再用无限长 `Column` 把外层 `RunBubble` 撑到 15,000px，而是挂载 `heightIn(max = 320.dp)` 的内部 `LazyColumn(key = { it.stepKey }, contentType = { it.kind })`。
   - **收益**：哪怕一次 Run 调了 100 个工具且用户把每个工具详情都点开，Compose 在任何一帧最多只组合与测量视口内的 **5~6 个工具节点**（`O(1)` 帧开销）；气泡总高度封顶在 `320dp + 正文高度`，彻底杜绝巨型 Item 首展卡死与滑入视口掉帧。
   - **嵌套滚动无缝交接**：复用经过验证的原生嵌套滚动连接（[D17]），用户在轨迹舱内上下滑看工具时，手指触发阅读意图（`scroll.read()` 保位不抢底）；滑到舱顶/舱底继续滑则平滑交接给外层会话列表；同时提供右上角「全屏轨迹视图」按钮，点开在独立 Sheet/子路由中全屏畅览百步工具链。
2. **高压防线 ② · GPU 硬件加速纹理上限与毛玻璃（Glass）保护（[D48, D50, D68]）**
   - **问题根源**：Android HardwareUI 的 `RenderNode` 若开启 `CompositingStrategy.Offscreen`（或 `alpha < 1f` 触发隐式离屏缓冲），当节点高度超过 GPU `GL_MAX_TEXTURE_SIZE`（常见 8,192px 或 16,384px）时，轻则掉帧暴增，重则图层丢失变黑块（RikkaHub 源码已踩同款坑 [R01]）。
   - **硬约束**：
     - `RunBubble` 外壳**严禁**设置 `CompositingStrategy.Offscreen` 或整泡级半透明 `graphicsLayer(alpha < 1f)`；折叠呼吸脉冲只挂在 24dp 高的 `ProcessFoldBar` 小行上。
     - 纯色、噪点、渐变、图片表面一律用 `Modifier.drawWithCache` / `drawBehind` 直接向硬件 Canvas 绘制圆角路径（硬件 Canvas 自动按屏幕视口裁剪栅格化，不分配整泡尺寸纹理 [D20, D21]）。
     - 开启毛玻璃（`SurfaceFill.Glass`）时，若单个 `RunBubble` 高度超过 `2 × viewportHeight`，毛玻璃采样层自动按父视口可见交集裁剪，避免对屏外数千像素做无意义的实时高斯模糊（[D68]）。
3. **高压防线 ③ · 流式长正文 `O(尾块)` 隔离与后台增量管线（[D38, D40, P12, P13]）**
   - **后台单通道准备（`RunDocumentStore`）**：显示正则换肤（`DisplaySkin`）+ AST 编译（`ChatDocumentCompiler`）全在 `Dispatchers.Default.limitedParallelism(2)` 执行，主线程零解析、零正则。
   - **块级重组与测量隔离**：`ChatDocument.blocks` 中每个已闭合前序块均为 `@Immutable` 且持有稳定 `blockId` 与 `blockDependencyRevision`。在 `AnswerSection` 中按 `key(block.blockId)` 渲染：流式新 chunk 到来时，前 $N-1$ 个稳定块命中 Compose **Strong Skipping（[D40]）零重组**，只有第 $N$ 个正在生长的尾块参与本帧测量与文字排版！
   - **代码块与工具输出硬上界**：继续沿用已验证的「代码块超 50 行即时冻结预览 + 16 行分片显示列表缓存 + 单一完整 `CodeViewer`」以及「工具 JSON 进程内小 LRU 缓存（绝不入 `Bundle`）」。
   - **单一下游显现游标（消除多层动画叠加）**：活动流式正文只由 `LiveRunPacer` 按帧时间自适应推进字符/自然行预算，**撤掉块级弹簧 + 泡级弹簧的层叠 `animateContentSize` 嵌套**（对齐 Heer & Robertson [P09] 与 `ui-rules.md` §3.9.2），离散折叠动作才走 `220ms` 显式过渡。

---

### 3.4 滚动、跟随与 Home 读位恢复的极简收口

把单个 Run 还原为单个顶层 `RunBubble` Item 后，昨日方案里最复杂的滚动与读位难题瞬间降维 80%：

1. **列表结构稳定性**：一次 Run 从排队、思考、31 个工具到流式正文结束，外层 `LazyColumn` 的 Item 总数**恒定不变**，且该项 `key = "run:$runId"` 永不改变！不再发生「过程头插一行、每个工具插一行、每段正文裂变插一行」引起的列表索引漂移与首现跳动。
2. **跟随与手势归因（保留精华）**：完整保留 `MessageScrollController`（`Following` / `Detached` 两态，`24dp` 脱离 / `12dp` 滞回复跟）与 `MessageScrollInput`（区分真实手指拖动/惯性与程序 `BringIntoView`）。跟随态下仅观察末项 `RunBubble` 底边相对锚线（`viewportEnd - bottomAnchorPadding`）的探出量做单入口 `scrollBy` 补齐。
3. **Home 往返与配置旋转读位恢复（砍掉 17KB 全表追踪器）**：
   - **平时滚动零追踪开销**：彻底删除 `DocumentReadPositions`、`ChatPageLayout`、`ChatLayoutBridge`、`RowResourceDelivery`。
   - **常规恢复锚点**：直接读取 `LazyListState.firstVisibleItemIndex` 对应的 `itemKey`（如 `"run:xxx"`）与 `firstVisibleItemScrollOffset`。因为 `RunBubble` 本身就是一个稳定的列表项，95% 场景（含 Home 往返未重排区域）一次 `scrollToItem(runIndex, offset)` 即像素级原位恢复！
   - **跨宽度/字号重排或后台追加保位**：离场（进 Home）瞬间仅对**当前视口顶部的那 1 个可见 `RunBubble`** 记录固定快照基线（离场前已见文本长度 + 视口内首可见块的 `blockId / s1Offset`）。从 Home 返回时：若原为 `Detached`（或原为 `Following` 但后台暴增已超出 `24dp` 跟随带），先按离场读锚恢复原阅读位置，绝不把后台积压当新字流从头重播，也绝不强拉到底部（严格遵守既有 Home 产品铁律）。

---

### 3.5 旧机制替代与彻底删除总账（Deletion Ledger）

切换至 `RunBubble` 主链同批次彻底清理以下为扁平 `ChatRow` 制造的文件群（严禁留双轨死代码）：

| 待删除文件群（共约 58~62 个文件） | 原职责（为何存在） | 新方案接替者 |
|---|---|---|
| `FlatMessageRow.kt`、`FlatMessageChrome.kt`、`FlatMessageParts.kt` | 将拆碎的顶层 `ChatRow` 分别渲染为头/过程/块/底 | `RunBubble.kt`、`UserBubble.kt`、`RunHeader.kt`、`RunFooter.kt` |
| `TimelineSurfaceLayer.kt`、`presentation/SharedSurfaceBackdrop.kt`、`ChatRowSurfaceSample.kt` | 在 `LazyColumn` 背后按可见行实时合框画假气泡壳与玻璃节点 | `RunBubble` 与 `UserBubble` 各自真实的单 `Surface` 修饰符 |
| `presentation/ChatRowProtocol.kt`、`TimelineRowStructure.kt`、`TimelineTextSlices.kt` | 将单条消息切碎成顶层行并计算 `isFirstInSurface` / 续片号 | `RunGroupProjector.kt`（直接产出 `UserTurn` 与 `AgentRun`） |
| `presentation/ChatLayoutBridge.kt`、`ChatPageLayout.kt`、`ChatRowPlacement.kt`、`RowResourceDelivery.kt` | 跨几十个碎行核对测量周期、租约 token 与资源回执 | 单项 `RunBubble` 原生测量 + 恢复期单目标确认 |
| `DocumentReadPositions.kt`、`LegacyReadPosition.kt`、`presentation/ReadAnchorProtocol.kt` | 常驻追踪全页每行字符坐标与旧切片读位转换 | `RunScrollAnchor.kt`（轻量 `(itemKey, offsetPx, blockId?)`） |
| `CanonicalMessageSelection.kt`、`CanonicalSelectionDocument.kt`、`CanonicalSelectionLifecycle.kt`、`InlineMessageSelection.kt`、`DocumentInlineSelection.kt`、`ChatRowSelectionSample.kt` | 跨已回收/未组合的多个顶层 `ChatRow` 拼接原生选区 | `RunBubble` 正文区单一原生 `SelectionContainer` + `DocumentCopyAdapter`（保公式/代码原文） |
| `MessageTimelinePage.kt`、`MessageTimelineBody.kt`、`MessageTimelineState.kt`、`MessageTimelineEffects.kt`、`TimelineProcessExpansion.kt`、`presentation/TimelineProjection.kt`、`TimelineDocuments.kt`、`TimelineBootstrap.kt`、`TimelineSkinBootstrap.kt`、`TimelineSemanticLoading.kt`、`TextPresentation.kt`、`PresentationOwnership.kt` | 扁平行时间线的多层组合期状态同步器 | 收敛为清晰的四件套：`ConversationTimeline.kt` + `RunTimelineState.kt` + `RunDocumentStore.kt` + `LiveRunPacer.kt` |
| `StreamBlockEntry.kt`、`HomeTextRecovery.kt`、`FinalMarkdownCache.kt`（旧包装） | 碎行首现落位门与旧缓存桥接壳 | `RunDocumentStore` 统一缓存准备 + `MessageScrollController` 尾泡落位 |

---

## §4 分阶段施工批次与验收口径

按「每批独立可编译、先立数据与单泡原型、再切主链并同批删旧、最后真机交用户验收」分 **4 个连续批次**推进：

| 批次 | 核心交付物 | 机器门禁与验证标准 |
|---|---|---|
| **Phase 1 · `run_id` 持久归属与 `RunGroupProjector`** | ①（经用户确认备份后）`MessageEntity` 补 `run_id` 列并 bump `MioDatabase` 版本；`SendTurnPipeline` / `FlowTurnService` / `TurnPipelines` 全链写入 `runId`；<br>② 实现纯 JVM `RunGroupProjector`（覆盖单段多工具、轮内 `STEER`、`SAME_RUN` 回执、非用户触发卡、`FLOW`、分支切换、旧空 `run_id` 兜底） | 新增 `RunGroupProjectorTest` 全矩阵 JVM 单测（31 工具同 `runKey`、重生分叉不串泡、迟到 `NEW_RUN` 不塞旧泡）+ `:core:database` / `:core:agent` / `:core:runtime` 全绿 |
| **Phase 2 · `RunDocumentStore` 与分层自适应 `RunBubble` 核心组件** | ① 后台统一准备器 `RunDocumentStore`（整合换肤 + AST 编译 + 稳定块缓存，静态历史零游标直出，活动尾泡单 `LiveRunPacer`）；<br>② 实现 `UserBubble` 与 `RunBubble`（含**整泡一键折叠胶囊** + **泡内 L0/L1/L2 自适应过程舱 `BoundedTrajectoryLazyBox`** + 原生单 `SelectionContainer` + 五材质真实单 `Surface`） | Robolectric 布局与组件测试：① 整泡折叠零正文/工具组合节点；② 31 个展开工具走 `320.dp` 虚拟舱仅组合可见子集（`< 10` 个节点）；③ 冷首稿原子交付不闪空壳；④ 跨块代码/公式原文复制精确 |
| **Phase 3 · 主聊天 / Home / 任务详情全面接线与 60 文件大清扫** | ① `MessageList` 切至 `ConversationTimeline`；接入 `MessageScrollController` 与轻量 `RunScrollAnchor`（保留全部 Home 往返保位与复跟契约）；<br>② **同批次按 §3.5 删除表彻底铲除全部 ~60 个扁平行/伪底板/跨行桥旧文件**；同步 `FILETREE.md` 与 `design/docs/渲染/` 成品文档 | `:feature:chat:testDebugUnitTest` 全量回归、`:app:compileDebugKotlin`、`lineGate`（单文件 ≤300 行硬门）、`popoverGate`、`agentBoundaryGate`、`lintVitalRelease` 全绿；统计并公示 `feature/chat` 净减文件数与行数 |
| **Phase 4 · Release 出包覆盖装机与用户真机验收** | 构建正式签名 Release APK，`adb -s ca772abf install -r` 覆盖装入目标机 RMX3823（遵守 `AGENTS.md` §0.0① 机器绝不碰 UI），向用户交付定点验收清单 | 由用户真机目视验收下方 V01–V12 观感与高压流畅度 |

### 用户真机验收清单（Phase 4 交付时提供）

1. **V01 整泡观感与一键整泡折叠**：发起带思考+工具+正文的对话，观察是否自始至终为**唯一完整圆角气泡**；点击气泡顶栏「收起」，验证整泡平滑折叠为单行结果摘要胶囊，再点展开原位还原。
2. **V02 运行中折叠不抢权**：工具循环进行中收起整个 Run 气泡，观察摘要条状态实时跳动但气泡绝不擅自弹开；运行结束后点开完整无缺。
3. **V03 31+ 工具高压全展开**：触发连续 20~30+ 次工具调用并展开过程舱，验证超过 6 步自动进入泡内顺滑虚拟舱，外层滑动与舱内查看均无卡顿、无黑块、无裂泡。
4. **V04 五种材质与 Android 16 边缘拉伸**：依次切换纯色、噪点颗粒、渐变、背景图、毛玻璃（Glass），并上下拉动触顶/触底，验证外壳、描边与内容 100% 一体运动，零错位、零接缝。
5. **V05 原位跨段选字**：长按 `RunBubble` 正文跨段落、代码块、公式拖动手柄选择并复制，验证手柄连续顺滑、复制文本保留完整代码与公式源码，且不混入工具头与底栏按钮文字。
6. **V06 跟随、离底保位与 Home 往返**：流式生成中贴底自动跟随；上滑阅读历史或展开过程即停住保位；切去 Home 等后台跑完再回聊天页，验证阅读位置稳稳停在离场那句话，不乱跳到底。

---

## §5 风险、权衡与事前预告项

1. **数据库 Schema 变更事前预告（`AGENTS.md` §0.1 铁律）**：Phase 1 若在 `MessageEntity` 增加 `run_id` 列，按仓库主库 `fallbackToDestructiveMigration` 规则会触发**清库重建（破坏本地会话数据）**。因此：**本轮纯方案阶段绝不动库**；待用户拍板开工前，若选择加列方案，必先请用户导出 `.mcb` 备份后再执行 bump；若用户希望保现有真机聊天记录零清库，也可采用备选无损方案——将 `run_id ↔ message_id` 映射写入已有的 `run_terminal` / 新建无迁移附加表或会话事件侧索引（零清库，待用户二选一拍板）。
2. **L2 过程虚拟舱的手势边界知情**：当单次 Run 工具步数 `> 6` 且用户主动展开过程舱时，采用 `320.dp` 有界内部滚动窗是为了在物理上消灭万像素巨型节点与 GPU 离屏纹理风险；≤6 步的日常对话仍为纯自然高度无内滚。如需无内滚全屏浏览长轨迹，直接点过程舱顶栏「全屏轨迹」进入独立视图即可。
3. **并行工作区保护**：当前工作区存在 `core:comfyeditor`、`feature:automation` 等未提交改动，施工与提交时严格按模块与文件白名单操作，绝不回滚或污染并行开发成果。

---

## §6 实施记录

- **2026-11-26（方案重评与立项交付）**：完成本地 `feature/chat` 322 文件 / 30,897 行全量结构解剖与 `core` 层 4 类 Run 落库路径核实；完成 9 个开源/生产项目源码、16 篇学术论文与 70 篇官方文档在线核验（见 [分层重构研究证据库.md](分层重构研究证据库.md)）；制定本《分层自适应 Run 气泡重构方案》，等待用户定案授权后启动 Phase 1。
