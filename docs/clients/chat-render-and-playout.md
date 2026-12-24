> **状态**：CANONICAL · **最后核对**：2026-12-25 · **覆盖范围**：Android 与 Desktop 主聊天回合（Turn）呈现、120Hz 视口预热与代码块裁剪、流式出字平滑、AST 编译与 `.mdpack` v5 缓存、块级虚拟化、WebView 沙盒及滚动锚定

# 对话渲染引擎、流式出字与时间线滚动契约

本文描述消息上屏前后涉及的核心渲染与滚动管线，涵盖 Android `feature/chat`（241 文件）、`client/contentui`（91 文件）、`client/websandbox`（8 文件），以及 Desktop `MarkdownRenderer` 与 `useTimelineScroll`。工具卡片、Diff、A2UI 与 MCP Apps 契约见 [docs/tools/external-and-ui.md](../tools/external-and-ui.md)。

---

## 一、主聊天列表与回合（Turn）分层契约

Android、Desktop 与 Web 三端共用以下时间线布局约束：

1. **正向列表布局**：顶部为历史消息、底部为最新消息，不使用 `reverseLayout = true`，避免窗口尺寸切换、动态内容高度变化及顶部锚定失控。
2. **单消息单列表项与回合（Turn）分层**：
   - **列表键 1:1 对应**：Android 外层 `LazyColumn`（`MessageReadRow`）与 Desktop DOM（`.mio-message-row`）同 `ChatMessage` 一一对应，不将单条长消息拆分为多个外层列表项。
   - **可见切片 `O(N)` 回合推导**：Android [ChatTurnPresentation.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/ChatTurnPresentation.kt)（带 `TurnPresentationCache` 历史前缀引用复用）与 Desktop [turnGrouping.ts](../../desktop/src/features/chat/timeline/turnGrouping.ts)（`persistedTurnScan` + 流式尾部 `O(1)` `computeDesktopTurnStep`，零历史 `.parts` 重读）均以真实用户发言/盘中 Steer、`SCHEDULE`/`EXTERNAL`/`MEMORY`/`NEW_RUN` 事件、`Summary` 摘要及 `Model` 模式切换模型作为回合边界。
   - **Android 过程、正文与交付三路分流**：
     - 回合内仅首条可见助手项渲染头像，并在顶栏右侧挂载 `TurnProcessPill`（汇总整回合思考、10 态工具、钩子与折入的 `GOAL`/`SAME_RUN` 续跑回执；点击打开 M3 1.5 两档底抽屉 `ProcessExecutionSheet`，纯过程无正文阶段不渲染空气泡壳）；
     - 气泡体（[BubbleParts.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/BubbleParts.kt)）仅承载正文与富媒体卡片，同回合多段正文气泡读取 `LocalMioStyleKit.current.shapes`（`groupOuterCorner` / `groupInnerCorner` / `groupItemSpacing`）做分段圆角融合；
     - 交付文件拆至气泡下方横向滑动条 [DeliverableBar.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/DeliverableBar.kt)；
     - 独立 `Summary` 摘要卡不包外层气泡壳，快捷操作栏与回合聚合统计收口于尾气泡。
   - **Desktop 大屏内联呈现**：同回合仅首条消息显示头像，非 `user` 唤醒消息分流至 [EventTriggerCard.tsx](../../desktop/src/features/chat/timeline/EventTriggerCard.tsx)，思考、工具与钩子在气泡内通过无框透明时间线 [ProcessFoldRow.tsx](../../desktop/src/features/chat/timeline/ProcessFoldRow.tsx)（左侧 `1.5px` 竖线连接）内联展开。
3. **发送贴顶阶段锚定（`TopStageAnchor`）**：用户发送消息后将用户气泡底边贴齐视口上方安全区，为下方流式助手回复留出阅读空间；用户一旦手动上滚回翻即切入阅读历史态，不再强行拉回底部。
4. **超长气泡与复杂光学表面双图层隔离（`ViewportClampedGlassSurface`）**：Android 用户与助手气泡通过 [ViewportClampedGlassSurface.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/ViewportClampedGlassSurface.kt) 保持单一连续外圆角（支持 `shapes.shapeFor` 超椭圆曲率）与描边，内部玻璃模糊采样层按 `128px` 分桶 + `64px` 滞回钳制在可视窗口 `±256px` 内，且非玻璃多层阴影/颗粒表面同样按 `SurfaceStyle.opticalProfile()` 将前景正文隔离至独立 `RenderNode`，避免万字长文触发 Compose `Constraints` `262,143px` 上限或滚动重录外壳。
5. **列表级离屏预热、细粒度 `contentType` 与恒定回调**：
   - `MessageListBody` 经 `ChatViewportLayoutPrewarmer`（调用 `:client:contentui` `MarkdownViewportPrewarmer`）按可视区间与滑动方向对前方缓冲区内的全部定稿 `PreparedMessage` 统一在 `ContentPreparationDispatcher` 预热 `ParagraphLayoutCache`、`CodeBlockLayoutCache` 与表格布局，覆盖所有非虚拟化与虚拟化消息；
   - `messageRowContentType` 按实际气泡体复杂度细分为多档（用户、事件触发、摘要、流式、纯过程头、媒体卡、代码/表格、长散文、短文本），避免已折入顶栏胶囊的过程项污染富文本预取均值；`MessageList` 的 `gatedActions` 经 `rememberUpdatedState` 维持会话级稳定引用，防止流式增量触发历史气泡级联重组。

---

## 二、Android 渲染与流式平滑管线

### 2.1 `AdaptiveDeltaDepot`（流式出字平滑器）

源码：[AdaptiveDeltaDepot.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/AdaptiveDeltaDepot.kt)（386 行）

- **设计目标**：LLM SSE 网络分片通常呈突发到达（例如停顿 300ms 后单次涌入 40 个字符），直接上屏会造成视觉跳顿并高频触发 Compose 重组。
- **排空机制**：
  - 维护入站增量缓冲队列与到达速率 EMA 估计，按 16ms / 50ms 节拍自适应排空输出（队列积压时加速追赶，流结束时一次性冲刷完毕）；
  - 检测到用户正在滚动列表时切入滑动暂停无损缓冲，期间不丢字符、不抢占滚动帧，停滚后无缝恢复输出。

### 2.2 `ChatPresentationPipeline`（离屏预处理管线）

源码：`feature/chat/pipeline/`（15 文件，1,855 行）

在 Compose 组合线程之外异步执行四步预处理：
1. 展示层正则替换（`display` 作用域正则规则）；
2. 行内引用与来源链接归一化；
3. 两阶段可视优先准备：优先编排当前视口内消息保障首帧渲染，随后在后台预编译相邻消息；
4. 读取 `.mdpack` v5 磁盘缓存跳过重复解析，并执行 A2UI 冷预热。

### 2.3 `client/contentui` AST 编译器与 `.mdpack` v5 缓存

源码：`client/contentui/`（91 个生产文件，含 `render/` 48 文件、`document/` 26 文件、`cache/` 2 文件、`diagnostics/` 2 文件）

- **`ChatDocumentCompiler` 4 路径分流**：
  1. **纯文本快路径**：无 Markdown 标记时直接走 `SettledProse`；
  2. **轻量行内富文本路径**：仅含基础行内样式时跳过重型块级构建；
  3. **完整 AST 块级编译路径**：基于 `client/renderengine`（103 文件）与 `client/highlight`（23 文件），维护 `SourceMap` S0→S1→S2→S3 区间映射供选区复制与点击回溯；
  4. **内嵌 HTML 适配路径**：由 `HtmlContextAdapter` 识别完整或片段 HTML 块并转交沙盒预览。
- **`.mdpack` v5 二进制持久化缓存（`FinalMarkdownCodec`）**：将已定稿（非流式）消息的编译结果序列化落盘，内置 CRC32 校验与 AST 深度上限保护，加速冷启动长会话回看。
- **散文合批、代码块行组裁剪与块级视口虚拟化**：
  - **散文合批与代码块纵向裁剪**：定稿消息先经 `SettledProseBatcher` 将连续段落、标题、列表与分割线扁平合批为 `ProseRun`，配合 `SettledProseViewportCullNode`、`CodeBlockViewportCullNode`（>10 行定稿代码块按 8 行分块预测量，绘制期仅提交可视行组且语义节点剥离语法着色 Span）与无 `SubcomposeLayout` 表格 `TableViewportCullNode` 执行视口剔除；`A2uiColumn` 以 `96px` 量化分桶重摆放消除逐像素滑动二次重排；
  - **动态计权与虚拟化切入**：`segmentComplexityWeight(ProseRun)` 按内部展开条目与字符体量累加权重，避免多段散文被低估为 `weight = 1`；由 `shouldEngageVirtualization` 与 `VirtualizationLatch` 判定——定稿消息满足 `>= 48` 块，或复杂度权重 `>= 40` 且估算总高 `> 1.5x` 视口（流式定稿后自动允许切入虚拟化），流式在线期仅在 `>= 48` 块时切入避免布局模式跳变；
  - **高度索引与预热**：切入后由 `FenwickHeightIndex` 树状数组前缀和与 `TypedMarkdownSlotReusePolicy` 槽位复用驱动 `VirtualizedMarkdownSegmentsColumn` 按视口窗口懒组合，并与 `ChatViewportLayoutPrewarmer` 共享 `ChatTextMeasurementExecutor` 后台预测量。

### 2.4 `client/websandbox` 与 `RichContentHost`（全屏 HTML / Mermaid 沙盒）

源码：`client/websandbox/`（8 文件，832 行）· `feature/chat/.../richcontent/`（12 文件，802 行）

- **`SandboxWebViewClient.kt` 网络拦截**：提供 3 档 `SandboxNetworkPolicy`（`Offline` / `AllowAllExternal` / `AllowHttpsHosts`），按 Fail-Closed 策略拦截 localhost、云元数据端点、RFC1918、CGNAT、ULA、八/十六进制 IPv4、IPv6 映射地址、NAT64（`64:ff9b::/96`、`64:ff9b:1::/48`）与 6to4（`2002::/16`），同时豁免 `198.18.0.0/15` TUN Fake-IP 网段以兼容本地透明代理环境。
- **`RichContentHost` 单例共享 WebView**：
  - 全屏预览 HTML 或 Mermaid 时复用单一懒加载 WebView 实例；
  - `RichContentAssetMap` 将常用 CDN 脚本请求映射至 APK 内置本地静态资源，支持离线渲染；
  - `vh` 视口校准：通过 `calibrateVhChannel`、`pinBodyHeightAtSource` 与 400ms 延迟 `REPAIR_VH_JS` 修复 Android WebView 初次布局时的 `100vh` 高度塌陷；
  - `RichActivationSession` 监听 `VisualState` 绘制完成后再切换可见态，并处理 `onRenderProcessGone` 渲染进程崩溃自愈与 `onTrimMemory(TRIM_RUNNING_CRITICAL)` 空闲释放。

### 2.5 Android 对话周边模块

- **输入栏与任务栏（`feature/chat/composer/`，37 文件 / 4,691 行）**：
  - `ComposerTaskBar`：待发队列提权、停止并发送、队列项编辑、长期目标进度条与任务清单勾选；
  - `SlashCommandPopup` + `SlashCommandResultSheet`：客户端斜杠命令（`/help`、`/status`、`/mode`、`/compact`、`/skills`）及技能快捷触发；
  - 上下文与会话配置：`ContextRing`（上下文占用环）、`ConfigBoxMenu` / `ConfigBoxPermissionMenu`、`SessionSandboxSection`、`InAppFilesPicker`、`AttachSheet`。
- **历史、追踪与后台中心**：`SessionHistoryPane`（Trace / Stats 双视图）、`TraceDetailScreen`、`BackgroundCenter`（后台作业、子代理与 Shadow-Git 检查点三面板）。

---

## 三、Desktop / Web 渲染与滚动引擎

### 3.1 `MarkdownRenderer` 与 `mioSlimShikiPlugin`

源码：[MarkdownRenderer.tsx](../../desktop/src/shared/render/MarkdownRenderer.tsx) · [shikiSlim.ts](../../desktop/src/shared/render/shikiSlim.ts) · [vite.config.ts](../../desktop/vite.config.ts)

- **纯文本快路径（`isPlainProseText`）**：文本不含行内标记、链接、HTML 实体、块级语法或硬换行时，绕过 Streamdown、Shiki 与 KaTeX，直接拆分为 `<p>` 节点渲染。
- **富文本路径**：基于 `streamdown ^2.8.2` + `@streamdown/code` + `@streamdown/math`（开启 `singleDollarTextMath: true`）。
- **构建期体积裁剪**：`mioSlimShikiPlugin` 在打包阶段将 Shiki 从 242 种语言裁剪至 48 种常用语言、65 套主题裁剪至 2 套主题，并剥离冗余 Oniguruma WASM；`manualChunks` 独立拆出 `vendor-{react,icons,katex,core,markdown}`。

### 3.2 `useTimelineScroll` 与 `turnGrouping`

源码：[useTimelineScroll.ts](../../desktop/src/features/chat/timeline/useTimelineScroll.ts) · [chatScrollEngine.ts](../../desktop/src/features/chat/timeline/chatScrollEngine.ts) · [topStageAnchor.ts](../../desktop/src/features/chat/timeline/topStageAnchor.ts) · [turnGrouping.ts](../../desktop/src/features/chat/timeline/turnGrouping.ts)

- **滚动跟随状态机**：结合 `use-stick-to-bottom` 弹簧物理与移植自 Android 的 `FollowState`（`28px`/`12px` 吸附滞回、`holdRead` 用户回翻锁定、`pauseForExpansion` 折叠展开防抖）。
- **锚点追踪与分页**：`ScrollAnchorTracker` 采用 `scrollend` 事件加 220ms 超时兜底与归属消息 ID 校验；会话滚动位置由 `savedScrollMap`（64 会话 LRU，切节点时清空）保存，长历史按 80 + 40 可视窗口渐进分页加载。
- **增量回合推导与流式输入隔离**：`turnGrouping.ts` 仅对已落库可见切片执行 `scanDesktopTurnMeta`，流式 `liveReply` 增量走 `O(1)` `computeDesktopTurnStep` 单步递推；`ComposerBar` 采用 `React.memo` 配合 `ChatPage` 稳定化动作回调隔离 60Hz 流式正文增量重渲染，保障历史消息与输入区渲染稳定。
