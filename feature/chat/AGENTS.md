# feature/chat/AGENTS.md — Android 主聊天渲染与滚动模块死锁规约

本目录承载 Android 主聊天时间线、流式出字与滚动引擎。详细管线说明见 [chat-render-and-playout.md](../../docs/clients/chat-render-and-playout.md) 与 [ADR-0004](../../docs/adr/0004-single-track-timeline-and-sse-delta.md)。

## 已定案架构（严禁修改，排查 Bug 时严禁提议推翻）

1. **永久正向列表（`reverseLayout = false`）**：
   - `MessageList` / `MessageListBody` 的 `LazyColumn` 顶部固定为旧消息、底部固定为最新消息。
   - **严禁将主聊天列表改为 `reverseLayout = true`，也严禁在排查流式跳动或锚定问题时提议改用 `reverseLayout`**（受 `hygieneGate[H20]` 物理拦截）。
2. **永久沿用既有滚动与追底状态机**：
   - 滚动跟随、发送贴顶与用户回翻锁定统一由现有 `ScrollPhase` + `MessageScrollController` + `StickToBottomSpring` + `TopStageAnchor` + `FollowState` + `SavedScrollStore` 承载。
   - **严禁提议推翻、替换或重写这套状态机**。遇到流式抽搐、掉帧或追底滞后时，只能在现有框架内排查具体根因（例如：单行高度/阴影每帧重算阻塞主线程、流式切片条件被死分支堵死、新行入场/收尾动画与追底弹簧逐帧冲突、弹簧 `dt` 上限或尾段阈值参数）。
3. **6 类原生拍平积木行（`ChatTimelineRow`），禁气泡内二次虚拟化**：
   - `ChatTimelineRowBuilder` + `ChatTimelineRowsCache` 将时间线拍平为原生 `LazyColumn` 原子行：`TurnHeader`（32dp 头像 + `TurnProcessPill` 抽屉入口，思考/工具/钩子绝不塞进正文）、`AssistantBubble`（严格按过程块分隔拆成独立 TG 积木泡，严禁合并多轮正文；长文按 `MarkdownRenderSegment` 拍平无缝 `openTop`/`openBottom` 切片）、`TurnFooter`、`UserBubble`、`SummaryCard`、`EventTrigger`。
   - **严禁恢复旧版气泡内嵌套 `SubcomposeLayout` 二次虚拟化或估算高度表**。
4. **单源数据与缓存保池**：
   - 展示链路固定为 `ChatTimelineStore` → `ChatPresentationPipeline`（唯一预处理与 `.mdpack` v5 缓存）→ `ChatSessionSwitcher`（跨会话保留活跃列表池）；流式突发分片经 `AdaptiveDeltaDepot` 自适应排空。
5. **绘制性能与刷新率红线**：
   - 气泡与胶囊统一走 `GlassSurface`；对流式高频增高的行，警惕动态尺寸触发大位图阴影（如双层大半径 `dropShadow`）每帧 CPU 重算或额外入场 `expandVertically`/透明淡入与追底弹簧对打；高刷投票使用精确的 `preferredDisplayModeId` 而非模糊 `preferredRefreshRate`。

## 定向验证命令

```powershell
./gradlew :feature:chat:compileDebugKotlin :feature:chat:testDebugUnitTest :client:contentui:testDebugUnitTest
python tools/check_docs_and_contracts.py --hygiene
```
