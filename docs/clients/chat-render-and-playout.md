> **状态**：CANONICAL · **最后核对**：2026-12-23 · **覆盖范围**：Android 与 Desktop 主聊天回合（Turn）分层呈现、平滑出字（储煤仓）、AST 编译器与 `.mdpack` v5、块级视口虚拟化、WebView 沙盒与滚动锚定状态机

# 对话渲染引擎、平滑出字与时间线滚动契约

本篇聚焦**消息上屏之前与上屏之时**的核心渲染管线（Android `feature/chat` 241 文件 + `client/contentui` 91 文件 + `client/websandbox` 8 文件，以及 Desktop `MarkdownRenderer` + `useTimelineScroll`）。工具卡片、Diff、A2UI 与 MCP Apps 见 [docs/tools/external-and-ui.md](../tools/external-and-ui.md)。

---

## 一、主聊天列表硬红线与回合（Turn）分层契约（三端共守）

1. **永远正向列表**：顶部旧消息、底部新消息，绝不使用 `reverseLayout = true`（防窗口切换、动态高度变化与顶部贴锚失控）。
2. **单消息单列表项 + 回合（Turn）级分层与组合气泡**：
   - **列表键严格 1:1**：外层 `LazyColumn`（`MessageReadRow`）与桌面 DOM（`.mio-message-row`）同 `ChatMessage` 一一对应，绝不把单条长消息拆成多个外层列表 item；
   - **可见切片 $O(N)$ 回合衍生**：Android [ChatTurnPresentation.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/ChatTurnPresentation.kt)（带 `TurnPresentationCache` 历史前缀引用复用）与 Desktop [turnGrouping.ts](../../desktop/src/features/chat/timeline/turnGrouping.ts)（`persistedTurnScan` + 流式尾 $O(1)$ `computeDesktopTurnStep`，零历史 `.parts` 重读）以真实用户发言/盘中 Steer、`SCHEDULE`/`EXTERNAL`/`MEMORY`/`NEW_RUN` 事件、`Summary` 摘要及 `Model` 模式切模型作为硬回合边界；
   - **Android 过程/正文/交付三路分流**：回合内仅首条可见助手项渲染头像，并在顶栏右侧挂紧凑 `TurnProcessPill`（汇总整回合思考、10 态工具、钩子与折入的 `GOAL`/`SAME_RUN` 续跑回执，点击拉起 M3 1.5 两段底抽屉 `ProcessExecutionSheet`，纯过程无正文阶段零空气泡壳）；气泡体（[BubbleParts.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/BubbleParts.kt)）仅承载正文与富媒体卡片，同回合多段正文气泡消费 `LocalMioStyleKit.current.shapes`（`groupOuterCorner` / `groupInnerCorner` / `groupItemSpacing`）组合圆角分段融合；交付文件拆至气泡下方横向滑动薄卡带 [DeliverableBar.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/DeliverableBar.kt)；独立 `Summary` 摘要卡免外层气泡壳；快捷栏与整回合聚合统计收口于尾气泡；
   - **Desktop 大屏内联呈现**：同回合仅首条显示头像，非 `user` 唤醒消息分流至 [EventTriggerCard.tsx](../../desktop/src/features/chat/timeline/EventTriggerCard.tsx)，思考/工具/钩子在气泡内以无框零底色透明时间线 [ProcessFoldRow.tsx](../../desktop/src/features/chat/timeline/ProcessFoldRow.tsx)（左侧 `1.5px` 竖线连接）直铺展开。
3. **用户发消息贴顶阶段锚定 (`TopStageAnchor`)**：发送后把用户气泡底边贴到视口上方安全区，给下方流式助手回复留出完整阅读舞台，一旦用户手动回翻即切换为读历史态绝不强行拉回底部。
4. **超长气泡模糊层视口钳制 (`ViewportClampedGlassSurface`)**：Android 用户与助手气泡经 [ViewportClampedGlassSurface.kt](../../client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/ViewportClampedGlassSurface.kt) 保持单一连续外圆角壳与描边，内部玻璃模糊采样层按 `128px` 分桶 + `64px` 迟滞钳制在可视窗口 `±256px` 内（静态预模糊壁纸 `PreBlurredImage` 隔离在独立背景子层平移），杜绝万字长文触发 Compose `Constraints` `262,143px` 上限崩溃或分配巨型 GPU FBO。

---

## 二、Android 核心渲染与平滑出字引擎

### 2.1 `AdaptiveDeltaDepot`（“储煤仓”流式出字平滑器）
源码：[AdaptiveDeltaDepot.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/AdaptiveDeltaDepot.kt)（386 行）

- **解决什么问题**：LLM 网络 SSE 分片往往呈突发锯齿状（停顿 300ms 后瞬间涌入 40 字符），直接上屏会视觉跳帧且高频触发 Compose 重组。
- **核心机制**：
  - 维护入站增量缓冲队列与到达速率 EMA 估计，以 **16ms / 50ms** 节拍自适应平滑吐字（堆积多时加速追赶，流结束时一次性冲刷完毕）；
  - 当检测到用户正在滚动列表时进入**滑动暂停无损缓冲**，不丢字符、不抢占渲染帧，停滚后无缝续吐。

### 2.2 `ChatPresentationPipeline`（离屏预处理管线）
源码：`feature/chat/pipeline/`（15 文件，1,855 行）

- 在 Compose 组合线程之外异步完成：
  1. 展示层正则换皮（`display` 作用域正则规则）；
  2. 行内引用与来源链接归一化；
  3. **两阶段可视优先准备**：先编排当前视口内消息保障首帧零白屏，再后台预编译相邻消息；
  4. 命中 `.mdpack` v5 磁盘缓存跳过重复解析，并做 A2UI 冷预热。

### 2.3 `client/contentui` AST 优先编译器与 `.mdpack` v5 缓存
源码：`client/contentui/`（**91 个生产文件**，含 `render/` 48 文件、`document/` 26 文件、`cache/` 2 文件、`diagnostics/` 2 文件）

- **`ChatDocumentCompiler` 4 路径分流**：
  1. 纯文本快路径（零 Markdown 标记直接走 `SettledProse`）；
  2. 轻量行内富文本路径；
  3. 完整 AST 块级编译路径（基于 `client/renderengine` 103 文件 + `client/highlight` 23 文件，维护 `SourceMap` S0→S1→S2→S3 区间映射供选区复制与点击回溯）；
  4. 内嵌 HTML 适配路径（`HtmlContextAdapter` 识别完整/片段 HTML 块转交沙盒预览）。
- **`.mdpack` v5 二进制持久化缓存（`FinalMarkdownCodec`）**：对已定稿（非流式）消息的编译结果序列化落盘，内置 **CRC32 校验 + AST 深度上限保护**，冷启回看长会话毫秒级直出。
- **扁平散文合批与块级视口虚拟化**：
  - 定稿消息先经 `SettledProseBatcher` 将连续段落/标题/列表/分割线扁平合批为 `ProseRun`（配合 `SettledProseViewportCullNode` 与零 `SubcomposeLayout` 表格 `TableViewportCullNode` 执行绘制期视口剔除）；
  - 经 `shouldEngageVirtualization` + 单调锁存 `VirtualizationLatch` 判定（定稿消息满足 `>= 48` 块，或复杂度权重 `>= 40` 且估算总高 `> 1.5x` 视口；流式期仅在 `>= 48` 块时切入防中途翻模式），进入 `FenwickHeightIndex` 树状数组前缀和 + `TypedMarkdownSlotReusePolicy` 槽位复用驱动的 `VirtualizedMarkdownSegmentsColumn` 按视口窗口懒组合，并配合 `VirtualizedMarkdownPrewarmer` 与 `ChatTextMeasurementExecutor` 后台预热测量。

### 2.4 `client/websandbox` 与 `RichContentHost`（全屏 HTML / Mermaid 沙盒）
源码：`client/websandbox/`（8 文件，832 行）+ `feature/chat/.../richcontent/`（12 文件，802 行）

- **`SandboxWebViewClient.kt` 安全网**：提供 3 档 `SandboxNetworkPolicy`（`Offline` / `AllowAllExternal` / `AllowHttpsHosts`），Fail-Closed 拦截 localhost、云元数据、RFC1918、CGNAT、ULA、八/十六进制 IPv4、IPv6 映射、NAT64（`64:ff9b::/96`, `64:ff9b:1::/48`）与 6to4（`2002::/16`），**同时精确豁免 `198.18.0.0/15` TUN Fake-IP** 避免误杀代理环境。
- **`RichContentHost` 单例共享 WebView**：
  - 全屏预览 HTML / Mermaid 时复用单一懒加载 WebView 实例；
  - `RichContentAssetMap` 将常见 CDN 脚本拦截映射至 APK 内置本地资产（离线可用）；
  - **`vh` 视口校准**：通过 `calibrateVhChannel` + `pinBodyHeightAtSource` + 400ms 延迟 `REPAIR_VH_JS` 修复 Android WebView 初次布局 `100vh` 塌陷；
  - `RichActivationSession` 监听 `VisualState` 绘妥后无缝切换可见态；覆盖 `onRenderProcessGone` 崩退自愈与 `onTrimMemory(TRIM_RUNNING_CRITICAL)` 空闲释放。

### 2.5 Android 对话周边核心模块
- **输入栏与任务栏（`feature/chat/composer/`，37 文件 / 4,691 行）**：`ComposerTaskBar`（待发队列提权/停止并发送/编辑、长期目标进度条、任务清单勾选）、`SlashCommandPopup` + `SlashCommandResultSheet`（客户端斜杠命令 `/help`、`/status`、`/mode`、`/compact`、`/skills` 与技能快捷触发）、`ContextRing`（上下文占用环）、`ConfigBoxMenu` / `ConfigBoxPermissionMenu`、`SessionSandboxSection`、`InAppFilesPicker`、`AttachSheet`。
- **历史、追踪与后台中心**：`SessionHistoryPane`（Trace / Stats 双视图）、`TraceDetailScreen`、`BackgroundCenter`（后台作业 / 子代理 / Shadow-Git 检查点三面板）。

---

## 三、Desktop / Web 渲染与滚动引擎

### 3.1 `MarkdownRenderer` + `mioSlimShikiPlugin`
源码：[MarkdownRenderer.tsx](../../desktop/src/shared/render/MarkdownRenderer.tsx) · [shikiSlim.ts](../../desktop/src/shared/render/shikiSlim.ts) · [vite.config.ts](../../desktop/vite.config.ts)

- **纯文本快路径 (`isPlainProseText`)**：不含任何行内标记、链接、实体、块级语法或硬换行时，完全绕过 Streamdown/Shiki/KaTeX，直接拆分 `<p>`，显著降低普通对话 CPU 开销。
- **富文本路径**：基于 `streamdown ^2.8.2` + `@streamdown/code` + `@streamdown/math`（`singleDollarTextMath: true`）。
- **构建期体积裁剪**：`mioSlimShikiPlugin` 在打包期把 Shiki 从 242 语言裁至 **48 常用语言**、65 主题裁至 **2 套主题**并剥离多余 Oniguruma WASM；`manualChunks` 独立拆出 `vendor-{react,icons,katex,core,markdown}`。

### 3.2 `useTimelineScroll` 与 `turnGrouping`（单轨滚动与零重读回合推导）
源码：[useTimelineScroll.ts](../../desktop/src/features/chat/timeline/useTimelineScroll.ts) · [chatScrollEngine.ts](../../desktop/src/features/chat/timeline/chatScrollEngine.ts) · [topStageAnchor.ts](../../desktop/src/features/chat/timeline/topStageAnchor.ts) · [turnGrouping.ts](../../desktop/src/features/chat/timeline/turnGrouping.ts)

- 融合 `use-stick-to-bottom` 弹簧物理与移植自 Android 的 **`FollowState`**（`28px`/`12px` 吸附滞回、`holdRead` 用户回翻锁定、`pauseForExpansion` 折叠展开防抖）；
- `ScrollAnchorTracker` 使用 `scrollend` + 220ms 兜底与归属消息 ID 校验；
- 会话滚动位由 `savedScrollMap`（**64 会话 LRU**，随节点切换清零）记忆，长历史按 **80 + 40** 可视窗口渐进分页加载；
- `turnGrouping.ts` 仅对落库可见切片执行 `scanDesktopTurnMeta`，流式 `liveReply` 增量走 $O(1)$ `computeDesktopTurnStep` 单步续推，确保 60Hz 流式期间历史消息 `React.memo` 100% 命中。
