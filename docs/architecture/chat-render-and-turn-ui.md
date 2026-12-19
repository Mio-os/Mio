# 主聊天渲染、回合展示与极端长文虚拟化（按功能文件簇映射）

> **状态**：CANONICAL · **最后核对**：2026-12-20 · **覆盖范围**：Android / Desktop

本篇按**功能文件簇（Feature File Clusters）**梳理 Android Compose（`client/contentui` + `feature/chat`）与 Desktop/Web React（`desktop/src/features/chat` + `desktop/src/shared/render`）在主聊天消息展示、正文/执行分离、滚动锚定与极端长 Markdown 虚拟化上的真实文件分工、依赖流向与不可违背的性能/交互不变量。

---

## 1. 回合分组、融合气泡与事件触发卡片簇

解决的问题：**将线性持久化消息（`ChatMessage`）在展示期按 Agent 回合（Turn）做纯 $O(N)$ 衍生分组**，使同一回合内多条助手气泡仅显示一次顶部头像、合并为连续卡片组，并区分普通用户发言与外部/定时/目标唤醒事件。

| 端 | 文件 | 职责与核心输入/输出 | 关键不变量 |
|---|---|---|---|
| **Android** | [ChatTurnPresentation.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/ChatTurnPresentation.kt) | 纯函数扫描当前可见消息列表，生成每条消息的回合归属（是否首条画头像、卡片组圆角位置、是否折叠 `GOAL`/`SAME_RUN` 事件） | 不落库、不进 `LazyColumn.contentType`；用户发言/盘中 Steer/`SCHEDULE`/`EXTERNAL`/`MEMORY`/`NEW_RUN`/`Summary` 开启新回合 |
| **Android** | [MessageBubble.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/MessageBubble.kt) · [MessageBodyBubble.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/MessageBodyBubble.kt) · [MessageBubbleContent.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/MessageBubbleContent.kt) | 渲染单条消息壳、定向准直角圆角（用户右上 `6dp` / 助手左上 `6dp`）、同回合 Mio `CardGroup`（`20dp`/`4dp`/`2dp`）融合及操作栏 | 永远**一条消息 = 一个外层列表 item**；`Summary` 隐藏头像且免外层气泡壳 |
| **Android** | [EventTriggerCard.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/EventTriggerCard.kt) · [MessageHeader.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/MessageHeader.kt) · [MessageActions.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/MessageActions.kt) | 渲染定时/外部/记忆唤醒卡片、回合顶栏（头像 + 模型名 + 右侧过程胶囊）与底部操作栏（复制/朗读/重试/编辑） | 非 `user` 唤醒事件绝不冒充用户气泡；纯开场白隐藏「重试」 |
| **Desktop** | [turnGrouping.ts](../../desktop/src/features/chat/timeline/turnGrouping.ts) · [EventTriggerCard.tsx](../../desktop/src/features/chat/timeline/EventTriggerCard.tsx) · [MessageTimeline.tsx](../../desktop/src/features/chat/timeline/MessageTimeline.tsx) | `persistedTurnScan` 仅扫描落库历史切片，末尾 `liveReply` 流式增量走 $O(1)$ 单步推导 | 流式期间历史气泡 `.parts` 重读严格为 0；最近 80 条窗口分页加载 |

---

## 2. 正文与思考/工具执行分离簇（Muse 底抽屉 + 顶栏胶囊）

解决的问题：**把长思考过程与工具调用轨迹从主阅读流抽离**，主画面仅保留干净正文、图片与交互卡片，回合顶栏右侧放轻量过程胶囊，点击拉起统一底抽屉查看全部思考、工具入参/出参、子代理与本回合事件。

| 端 | 文件 | 职责与核心输入/输出 | 关键不变量 |
|---|---|---|---|
| **Android** | [AssistantProcessModel.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/AssistantProcessModel.kt) | 将单条/同回合 `ChatMessagePart` 密封分类为可见正文 vs 执行过程步骤（`hasVisibleAssistantBody` 无 `else` 穷举） | 仅独立/回复图与带有效 `videoReceiptId` 的完成媒体工具点亮正文壳；纯思考/工具阶段零空气泡壳 |
| **Android** | [TurnProcessPill.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/TurnProcessPill.kt) · [GeneratingIndicator.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/GeneratingIndicator.kt) | 回合顶栏右侧流程胶囊（展示思考/工具步数与实时阶段）与尾部生成指示器互斥协调 | 仅在无 `awaitingRetry` / `compactingStatus` 时抑制 `TailGeneratingIndicator`，绝不吞 429/503 重试与压缩提示 |
| **Android** | [ProcessExecutionSheet.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/ProcessExecutionSheet.kt) | M3 1.5 `ModalBottomSheet`（50%→95%、`WindowInsets(0)`、原生预测返回）集中展示思考、工具、`GOAL`/`SAME_RUN` 事件 | 严禁嵌套第二个 `ModalBottomSheet`；新会话 `null -> realSessionId` 转正保活不误关 |

---

## 3. 聊天列表滚动锚定与防抖簇

解决的问题：**实现「页面不跳不抖 > 读位不动 > 跟随贴底 > 精确对齐」**，消除拖手→甩滑竞态、流式置顶误解绑与高频 `getBoundingClientRect` 掉帧。

| 端 | 文件 | 职责与核心输入/输出 | 关键不变量 |
|---|---|---|---|
| **Android** | [MessageList.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/MessageList.kt) · [MessageListBody.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/MessageListBody.kt) · [MessageScrollController.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/MessageScrollController.kt) · [MessageListScrollEffects.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/MessageListScrollEffects.kt) | 正向 `LazyColumn`（`LazyLayoutCacheWindow(0.7f, 0.3f)`）+ 跟随贴底/读位恢复协调 | 永久**正向列表**（严禁 `reverseLayout = true`）；流式消息恒归 `assistant_rich` 稳定 `contentType` |
| **Android** | [TopStageAnchor.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/TopStageAnchor.kt) · [ListTouchFlag.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/ListTouchFlag.kt) · [FollowState.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/FollowState.kt) · [StickToBottomSpring.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/StickToBottomSpring.kt) | 新回合提问置顶锚点（未测量哨兵 `-1` 区别于 `0px`）、`pendingFlingHandoff` 消除拖手离手第 0 帧竞态、贴底弹簧 | 离手前先接力 `onPreFling` 再落手势态；用户手动滑离立即保住读位不强拉回底 |
| **Android** | [NativeMessageSelection.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/NativeMessageSelection.kt) · [InlineMessageSelection.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/InlineMessageSelection.kt) | 列表单点提升 `movableContentOf` 自由划词选字容器，避免每条气泡常驻 `DisableSelection` 吃掉合成开销 | 仅在激活划词态挂接选区外壳 |
| **Desktop** | [chatScrollEngine.ts](../../desktop/src/features/chat/timeline/chatScrollEngine.ts) | `ScrollAnchorTracker`（原生 `scrollend` + 220ms 防抖 + `useLayoutEffect` 会话所有权守卫） | 活跃滚动期 0 次 DOM 几何查询；气泡行禁 `content-visibility: auto`（仅静态 `contain: layout style`）；滚区禁容器级 `mask-image` |

---

## 4. 极端长 Markdown 虚拟化与段落/表格合批渲染簇

解决的问题：**单条消息含数万字、上百 Markdown 块或 240+ 格大表格时，在老设备上仍保持冷入屏零卡顿、快速甩滑零白帧**。

```mermaid
flowchart LR
    Raw["Markdown 源码"] --> Parse["MarkdownParseCache + MarkdownBlocks"]
    Parse --> Heuristic["VirtualizedMarkdownHeuristics (加权复杂度判定)"]
    Heuristic -->|"常规长度"| Prose["SettledProseBatcher (每 5 段合批) -> SettledProseRun"]
    Heuristic -->|"超长/重表格"| Virt["VirtualizedMarkdownColumn (SubcomposeSlotReusePolicy + FenwickHeightIndex)"]
    Prose --> Cull["SettledProseViewportCullNode (DrawModifierNode 同步视口裁剪)"]
    Virt --> Prewarm["VirtualizedMarkdownPrewarmer (方向前瞻 + limitedParallelism(2))"]
    Parse --> Table["MarkdownTable -> TablePreparation + TableViewportCullNode"]
    Parse --> Code["MarkdownCodeBlock -> CodeBlockLayoutCache + CodeHighlightText"]
```

| 端 | 文件簇 | 职责与核心设计 | 关键不变量 |
|---|---|---|---|
| **Android** | [SettledProseRun.kt](../../client/contentui/src/main/java/com/mine/mio/core/contentui/render/SettledProseRun.kt) · [SettledProseEntries.kt](../../client/contentui/src/main/java/com/mine/mio/core/contentui/render/SettledProseEntries.kt) · [SettledProseBatcher.kt](../../client/contentui/src/main/java/com/mine/mio/core/contentui/render/SettledProseBatcher.kt) · [SettledProseViewportCullNode.kt](../../client/contentui/src/main/java/com/mine/mio/core/contentui/render/SettledProseViewportCullNode.kt) · [SettledProseLinkSupport.kt](../../client/contentui/src/main/java/com/mine/mio/core/contentui/render/SettledProseLinkSupport.kt) | 将连续段落/嵌套列表/嵌套引用按每 5 段合批为不可变 `SettledProseEntry`，在 `DrawModifierNode + GlobalPositionAwareModifierNode` 内同步裁剪绘制与精准逐字链接点击 | 严禁在 `onGloballyPositioned` 写 Snapshot 状态；深浅色/内容变更必刷绘；`data class` 类体禁藏可变 `var` |
| **Android** | [VirtualizedMarkdownColumn.kt](../../client/contentui/src/main/java/com/mine/mio/core/contentui/render/VirtualizedMarkdownColumn.kt) · [VirtualizedMarkdownHeuristics.kt](../../client/contentui/src/main/java/com/mine/mio/core/contentui/render/VirtualizedMarkdownHeuristics.kt) · [VirtualizedMarkdownPrewarmer.kt](../../client/contentui/src/main/java/com/mine/mio/core/contentui/render/VirtualizedMarkdownPrewarmer.kt) · [VirtualizedBlockHeightCache.kt](../../client/contentui/src/main/java/com/mine/mio/core/contentui/render/VirtualizedBlockHeightCache.kt) · [FenwickHeightIndex.kt](../../client/contentui/src/main/java/com/mine/mio/core/contentui/render/FenwickHeightIndex.kt) | 树状数组前缀和定位可见块 + 按类型复用 Subcompose 槽位 + 后台有界协程前瞻排版预热 | `Lookahead` 严禁写入正式高度缓存；门槛按加权复杂度（`weight >= 40 && estHeight > 1.5×vp \|\| blocks >= 48`）且流式期单调锁存不翻切 |
| **Android** | [ParagraphLayoutCache.kt](../../client/contentui/src/main/java/com/mine/mio/core/contentui/render/ParagraphLayoutCache.kt) · [MarkdownTable.kt](../../client/contentui/src/main/java/com/mine/mio/core/contentui/render/MarkdownTable.kt) · [TablePreparation.kt](../../client/contentui/src/main/java/com/mine/mio/core/contentui/render/TablePreparation.kt) · [TableViewportCullNode.kt](../../client/contentui/src/main/java/com/mine/mio/core/contentui/render/TableViewportCullNode.kt) · [CodeBlockLayoutCache.kt](../../client/contentui/src/main/java/com/mine/mio/core/contentui/render/CodeBlockLayoutCache.kt) | LRU 复用 `TextMeasurer(cacheSize = 0)`（跨线程安全）、叶级 `Layout` + 视口行列裁剪表格、代码块排版缓存 | 严禁在滚动块套 `BoxWithConstraints` 或 `CompositingStrategy.Offscreen`；`> 24` 格表格严禁主线程同步测绘 |
| **Desktop** | [MarkdownRenderer.tsx](../../desktop/src/shared/render/MarkdownRenderer.tsx) | 纯文本快路径（`isPlainProseText` 先归一 CRLF 并严格对齐 GFM 边界）+ `Streamdown` / KaTeX / Shiki 精简高亮 | 纯文本快路径复用与 `Streamdown` 一致的 `whitespace-normal`，切换 Markdown 零重排跳动 |

---

## 5. A2UI v0.9 与 MCP Apps 交互卡片簇

解决的问题：**在聊天气泡内安全渲染结构化交互 UI 卡片（A2UI v0.9 载荷）与隔离沙箱网页应用（MCP Apps）**。

| 端 | 文件 | 职责与核心安全边界 |
|---|---|---|
| **Android** | [A2uiEnvelopeReader.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/a2ui/A2uiEnvelopeReader.kt) · [McpAppDialog.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/McpAppDialog.kt) · [RichContent.kt](../../client/contentui/src/main/java/com/mine/mio/core/contentui/RichContent.kt) | 流式增量解析 A2UI 协议信封；`McpAppDialog` 以无同源隔离 `WebView` + CSP 承载 MCP Apps |
| **Desktop** | [A2uiCard.tsx](../../desktop/src/shared/render/A2uiCard.tsx) · [McpAppCard.tsx](../../desktop/src/features/chat/timeline/McpAppCard.tsx) | 接入 Google 官方 `@a2ui/lit` / `@a2ui/react` v0.9 渲染器，并在入口施加载荷字节数、嵌套深度与数组长度 DoS 防护；`McpAppCard` 以严格无 `allow-same-origin` 沙箱 `iframe` 隔离 |

---

## 6. Android 内容渲染底座子文件簇总表（`client/contentui` 90 · `client/renderengine` 103 · `client/highlight` 23）

| 模块 / 子簇 | 文件数 | 代表文件 | 解决的问题与边界 |
|---|---:|---|---|
| **`contentui` 会话与编排** | 11 | `ContentSession.kt` · `ContentState.kt` · `ContentGeometry.kt` · `ContentUiNodeCaches.kt` · `LoadedCodeCompiler.kt` | 统一持有单条消息的解析快照、布局几何与按节点清理缓存，隔离跨会话脏排版 |
| **`contentui/document` + `html`** | 26 | `ChatDocument.kt` · `ChatDocumentCompiler.kt` · `ActiveTailPreparation.kt` · `HtmlDisplaySanitizer.kt` · `HtmlCssParser.kt` · `HtmlSourceDocument.kt` | 将 Markdown 与内嵌 HTML 编译为不可变块树，流式尾段仅增量重编激活块；HTML 展示经过严格消毒与样式子集解析 |
| **`contentui/render`** | 47 | `SettledProseRun.kt` · `SettledProseBatcher.kt` · `SettledProseViewportCullNode.kt` · `VirtualizedMarkdownColumn.kt` · `FenwickHeightIndex.kt` · `MarkdownTable.kt` · `TableViewportCullNode.kt` · `CodeBlockLayoutCache.kt` · `ContentRenderMemoryGate.kt` | Compose 原生块级绘制引擎（5 段合批、树状数组虚拟化、表格行列裁剪、代码块排版与内存压力回收） |
| **`contentui/cache` + `diagnostics`** | 6 | `FinalMarkdownCodec.kt` · `FinalMarkdownDiskStore.kt` · `BodyBuildProbe.kt` · `RichPerfProbe.kt` · `InlineContentSelection.kt` | 终态 `.mdpack` 磁盘持久化与帧耗时诊断探针（冷进复用磁盘预编译树免重复解析） |
| **`renderengine`（Markdown + LaTeX）** | 103 | `org/intellij/markdown/{ast,flavours/gfm,html,lexer,parser}/*` · `core/renderengine/latex/{LatexEngine.kt,LatexEnvironment.kt}` | 内置 CommonMark + GFM（表格/GitHub Alert/删除线）+ SFM 解析器与独立 LaTeX 数学排版引擎 |
| **`highlight`** | 23 | `client/highlight/` 词法高亮器与多语言语法表 | 面向移动端低延迟代码块着色的轻量词法分词器，与 `CodeHighlightText` 协作零主线程阻塞 |
