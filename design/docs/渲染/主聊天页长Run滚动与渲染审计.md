# 主聊天页长 Run 滚动与渲染审计

截至 2026-11-15，源码基准 `6d948dff`。范围覆盖主聊天页的消息投影、列表、过程折叠、正文、富内容与滚动副作用。本文依据源码路径判定执行条件和线程归属，帧耗时与瓶颈排序仍需同一条 Run 的真机时间线验证。

> 本文记录修复前的源码基线。当前行为见 [渲染管线与流式时序](渲染管线与流式时序.md)。

## 1. 默认折叠时，滑动会做什么

| 状态 | 实际工作 | 可见影响 |
|---|---|---|
| 过程段始终未打开 | `BubbleParts` 在组合中分组。每个 `ProcessFoldRow` 计算可见标题，并提前配对工具回显图、构造步骤列表。`RevealBox` 首次展开前跳过详情子树。 | 思考全文的 `Text`、工具参数/结果 JSON、diff 和回显图组件均未进入组合。步骤越多，首次组合和重入的元数据工作越多，即使只有少量正文。 |
| 过程段打开，单个步骤仍折叠 | 每个步骤头进入组合。工具行在组合中执行 `parseToolDiff` 来显示徽章，并检查参数/结果是否空白。思考步骤头在未完成时每 50ms 更新耗时。 | 过程段看起来只显示步骤标题时，支持的工具参数仍可能被同步解码。 |
| 曾展开，随后收起 | `RevealBox` 的 `everComposed` 在本次组合存活期间保留子树。布局回调执行时先测子树，再按进度缩到零高并裁剪。外层过程段和内层步骤套用同一机制。 | 收起后的子树仍可重组，若重新测量仍可承担详情布局成本。滚出并卸载后，普通 `remember` 的保留门会重置。展开状态本身由 `rememberSaveable` 管理。 |
| 启用显示脚本，过程段保持折叠 | `MessageBubble` 先传整组 parts 给显示换肤，再分组折叠。Text 和 Thinking 都可能进入缓存查询及换肤，未命中的正则在有并发上限的 Default 上执行。 | 隐藏思考仍可能发生正则计算和主线程的缓存查找、遍历及发布。长思考流式增长时可间接触发气泡重组。 |

因此，**从未展开的过程段不会因为滑动而渲染思考全文或解析工具详情**。确凿的例外是显示脚本处理隐藏思考，以及步骤配对、折叠标题等元数据处理。收起曾展开的段是另一条路径，它仍保有内容。正文里的原生 HTML `<details>` 又有不同边界，外层 Markdown/HTML 解析已经读到了其中的内容，折叠仅阻止子块进入 Compose。

证据见 [BubbleParts.kt §46](../../../feature/chat/src/main/java/com/mine/minechat/feature/chat/message/parts/BubbleParts.kt#L46)、[ProcessFoldRow.kt §60](../../../feature/chat/src/main/java/com/mine/minechat/feature/chat/message/parts/ProcessFoldRow.kt#L60)、[RevealBox.kt §22](../../../feature/chat/src/main/java/com/mine/minechat/feature/chat/message/parts/RevealBox.kt#L22)、[ThinkingStepRow.kt §80](../../../feature/chat/src/main/java/com/mine/minechat/feature/chat/message/parts/ThinkingStepRow.kt#L80)、[ProcessFoldSteps.kt §49](../../../feature/chat/src/main/java/com/mine/minechat/feature/chat/message/parts/ProcessFoldSteps.kt#L49)、[DisplaySkin.kt §29](../../../feature/chat/src/main/java/com/mine/minechat/feature/chat/message/DisplaySkin.kt#L29)、[DisplaySkinHandle.kt §39](../../../feature/chat/src/main/java/com/mine/minechat/feature/chat/message/DisplaySkinHandle.kt#L39) 和 [MarkdownDetails.kt §77](../../../feature/chat/src/main/java/com/mine/minechat/feature/chat/message/parts/richtext/MarkdownDetails.kt#L77)。

## 2. 正文一万字以内，仍可能在哪里掉帧

外层 `LazyColumn` 按**消息 ID**虚拟化。一个助手消息内的许多请求轮若积累在同一气泡，该气泡依然是一个 item。气泡内部用 `Column` 铺排过程头与正文，单个正文 part 条件允许时也用 `Column` 铺所有 Markdown 块。分页门槛针对进入 `MarkdownText` 的**单个 content**，要求超过 20,000 字符且首次组合时不在流式，故本例通常不会触发。稳定 key 能保留身份并帮助复用，无法把巨大 item 内部变成按视口虚拟化。手指始终在同一条消息内滑动时，仅凭像素偏移变化，不能推断发生了重组或重新解析。

- **回屏或首见时确有同步全文解析入口。** `MarkdownText` 第一次进入组合时同步调用 `parseToArtifactCached`。命中拿现成产物，未命中就在主线程执行公式抽取、Markdown → HTML、样式提取、jsoup、清洗和产物构造。只出现一次也可能超出单帧预算。内容之后变化通过 Default 的 `snapshotFlow` 分支处理，首次发射通常命中刚填入的缓存。CPU 同步函数内部没有挂起点，异步分支的 `mapLatest` 也无法打断已经进入解析函数的一次计算。
- **预热降低概率，仍有键错配和逐出。** 首屏窗口在会话装载时后台准备，后续后台补整批。Markdown 预热吃原始 Text/Summary，实际正文可经过换肤。两者内容不同即不同缓存键。全进程 LRU 容量是 512 个产物，按 content + LaTeX 开关计数，长 Run 的多段正文及流式版本都可能占槽。预热不执行原生 Thinking/Tool 的 Markdown 解析。
- **缓存全热仍有主线程工作。** `MarkdownText` 对新 artifact/冷组合执行 `select("pre")`、取顶层节点，并无条件计算分页前缀。前缀扫描调用 `wholeText()`，在未分页正文中完全没被使用。行内 `RichInlineCache` 未命中会遍历 DOM、构建 `AnnotatedString`、解析样式并同步测部分行内公式。命中后 Compose 仍需要在约束或布局失效时排版、测量与摆放。正文总字数相同，许多段落或一张复杂表格都可能比短块纯文字贵。
- **结束滚动后的位移与掉帧要分开看。** `MessageListScrollEffects` 按布局快照维护位置记忆和跟随状态。主动 `scrollBy` 要求当前跟随、无触摸、也无手势/惯性滚动。位置落盘已尾随去抖。只有滚动停住后被推一下时，应优先看跟随钉底或迟到的高度变化。滚动途中画面真的停一帧，才优先关联帧时间、解析、测量或绘制。
- **Debug 装机要单独看。** `MessagePartBlocks.logPartBlocks` 在 Debug 逐个 part 和块构建日志，折叠段的步骤还会再拼一次摘要。大量请求的气泡重新分组时，这笔开销随 part 数增长。Release 编译会移除该分支。

证据见 [MessageListBody.kt §48](../../../feature/chat/src/main/java/com/mine/minechat/feature/chat/message/MessageListBody.kt#L48)、[MessageListItems.kt §52](../../../feature/chat/src/main/java/com/mine/minechat/feature/chat/message/MessageListItems.kt#L52)、[MarkdownText.kt §69](../../../feature/chat/src/main/java/com/mine/minechat/feature/chat/message/parts/richtext/MarkdownText.kt#L69)、[MarkdownParseCache.kt §25](../../../feature/chat/src/main/java/com/mine/minechat/feature/chat/message/parts/richtext/MarkdownParseCache.kt#L25)、[MarkdownPreheat.kt §29](../../../feature/chat/src/main/java/com/mine/minechat/feature/chat/message/parts/richtext/MarkdownPreheat.kt#L29)、[BodyPaging.kt §16](../../../feature/chat/src/main/java/com/mine/minechat/feature/chat/message/parts/richtext/BodyPaging.kt#L16)、[MarkdownParagraphText.kt §61](../../../feature/chat/src/main/java/com/mine/minechat/feature/chat/message/parts/richtext/MarkdownParagraphText.kt#L61) 和 [MessageListScrollEffects.kt §79](../../../feature/chat/src/main/java/com/mine/minechat/feature/chat/message/MessageListScrollEffects.kt#L79)。组合、测量和绘制可分别失效，详见 [Android Developers 的 Compose 阶段说明](https://developer.android.com/develop/ui/compose/phases)。

## 3. 每段工作是否必要，能否异步或占位

| 环节 | 必要性与线程边界 | 处理方式与观感 |
|---|---|---|
| 消息列表投影与流式发布 | 发布当前消息和轮状态是必要的。历史列表合并、索引更新和显示脚本计算可以独立准备。`ChatUiStateProjection` 在宿主作用域合并消息，流式写侧已有合并窗口。流式才卡时才优先关联列表投影、换肤回写和高度动画。 | 保持流式输入反馈与可见前缀，尽量复用已完成 parts，以有界并发准备最新版本。纯滚动时先把写侧排除出主要嫌疑。 |
| 折叠头、过程步骤与复制文案 | 可见标题必须及时，内容全文和步骤配对无需为关闭状态构建。气泡操作行还会提前拼接可复制的原文与显示文本，可延到动作触发或按需准备。 | 先把 `pairToolImages` 移到展开内容路径。昂贵一次性工作按测量决定是否后台化。对已展开再收起的内容，收起动画结束后释放重子树，同时提升并保留展开选择、内滚位置等可恢复状态。这样能保留缓收和稳定读位，再展开可能有首建成本，宜靠缓存吸收。 |
| 正文解析与块元数据 | Markdown/HTML、清洗、代码提取、pre 序号、表格结构和可见文本统计都是数据准备，可在 Default 上做。分页前缀只在需要时计算。 | 优先移除未分页的前缀扫描，把纯 DOM 派生数据随 artifact 一起发布。用实际渲染版本预热将入屏的正文，限制并发与待办量，同一键合并在途任务。已显示内容变化时先留上一版，整版就绪后发布并校验键，避免原文露出、过期回写或旧会话串屏。 |
| 段落、测量和单条巨型气泡 | 样式无关的行内描述可以后台准备。最终换行、内联占位、语义、选择区与实际 Compose 布局依赖宽度、字体、主题和约束。表格现在仍有两轮子组合/测量。 | 如果解析热而帧栈落在布局，才考虑让重气泡内部按可见块延迟组合，或改平铺 item 模型。切分需要守住同一气泡外观、段间选区、复制、版本切换及滚动位置恢复，不能靠给所有气泡再套纵滚容器解决。缓存终尺寸时需考虑宽度、密度、字体缩放与内容版本。 |
| 工具详情、代码、公式、图片、富卡 | 工具 JSON 格式化已在 Default，diff 徽章解析仍同步。代码分词已后台，代码预览限 50 行，但正文仍需提取代码、准备预览并测量。块公式位图导出已后台，冷占位有同步尺寸计算。富卡后台快照读取/解码与 WebView 主线程工作并存。 | 工具头只消费精简的徽章数据，详情处理按展开付费。沿用等尺寸代码纯文本和公式/快照的终尺寸占位思路。图片和卡片有可靠尺寸时先预留尺寸，需要变高时按现有锚定纪律平滑展开。透明区、背景和毛玻璃属于绘制/合成成本，按同语料开关对照定责。 |
| 运行中折叠头与滚动状态 | 呼吸动画在运行时有意义。当前动画的 `.value` 在组合里读，即使最终通过 `graphicsLayer` 应用 alpha，头部仍可能随脉冲重组。 | 让图层 lambda 读取动画状态并维持原有观感。保持位置记录和跟随语义，只有时间线指向滚动副作用时才移除多余观察或触发。 |

证据见 [ChatUiStateProjection.kt §46](../../../feature/chat/src/main/java/com/mine/minechat/feature/chat/ChatUiStateProjection.kt#L46)、[ChatGenerationHost.kt §94](../../../feature/chat/src/main/java/com/mine/minechat/feature/chat/ChatGenerationHost.kt#L94)、[MessageBubble.kt §154](../../../feature/chat/src/main/java/com/mine/minechat/feature/chat/message/MessageBubble.kt#L154)、[ToolResultSections.kt §53](../../../feature/chat/src/main/java/com/mine/minechat/feature/chat/message/parts/ToolResultSections.kt#L53)、[MarkdownTable.kt §81](../../../feature/chat/src/main/java/com/mine/minechat/feature/chat/message/parts/richtext/MarkdownTable.kt#L81)、[CodeHighlightText.kt §34](../../../feature/chat/src/main/java/com/mine/minechat/feature/chat/message/parts/richtext/CodeHighlightText.kt#L34)、[MarkdownCodeBlock.kt §98](../../../feature/chat/src/main/java/com/mine/minechat/feature/chat/message/parts/richtext/MarkdownCodeBlock.kt#L98)、[LaTeX 适配](../../../core/renderengine/src/main/java/com/mine/minechat/core/renderengine/latex/LatexEngine.kt#L95) 和 [RichHtmlDirectEngine.kt §43](../../../feature/chat/src/main/java/com/mine/minechat/feature/chat/message/parts/richtext/richcontent/RichHtmlDirectEngine.kt#L43)。图层状态读取的依据见 [Android Developers 的 Compose 性能说明](https://developer.android.com/develop/ui/compose/performance/phases)。

### 异步与占位的取舍

- **历史消息回屏**优先直接首帧显示缓存产物。解析未命中且从未渲染过时，没有可靠终高就无法保证「立即出字、零主线程解析、零位移」同时成立。先用有界预热减少进入这个分支的次数。只有已有可信尺寸时才用等高占位，否则整条骨架变成富文会把慢帧换成阅读位置跳动。
- **流式更新**优先保持已画出的正文与格式，只替换就绪的新版。首段一时没有前版可用时按源头平滑长出，保持首字反馈，不先画整段原始 Markdown 再翻成富文。后台发布仍会触发主线程测量。需要控制一次提交的工作量，并守住读位不移、跟随态不填保底空白的规则。
- **局部富组件**更适合占位，因为可以知道或估计同一项的几何尺寸。公式位图和快照可只替换像素。显示脚本或 Markdown 开关可能改变布局语义，缓存需要按实际输入和配置命中。不要跨尺寸、版本或主题盲用占位几何。

## 4. 实施顺序与验收

1. **先做可确定的减法。** 移除未分页正文的 `wholeText()` 前缀扫描，关闭时不配对工具图，把 pre 序号等纯前置转换移出组合。折叠头读动画状态下沉至图层。这些调整不依赖更改气泡结构，也不需要增加占位。
2. **用帧时间线决定第二步。** 若超限帧对应 `ParseProbe` 主线程未命中，优先做实际显示键预热与异步冷解析，并以缓存热命中首帧为验收项。若解析命中而超限帧集中在组合/测量，追踪气泡内块数、长段落、表格和曾打开的隐藏树，按实测决定是否改虚拟化或收起后的子树生命周期。若主要落在 RenderThread/GPU，优先验证毛玻璃或富卡，而不是再改 Markdown 线程。
3. **验证行为与帧耗时。** 在可对比的 Release/profileable 构建中记录同一段的首次进入、回滚热缓存、展开后收起、以及流式滚动。用系统帧时间线对齐主线程、RenderThread 与现有 `RichPerfProbe` / `ChatScrollProbe`，比较掉帧位置、P95/P99 帧耗时、主线程解析未命中与首帧高度变化。现有 `块分派` 计时在 `forEach MarkdownBlock` 之前结束，不能当真实子块组合耗时。以设备实际帧周期判定是否超限。诊断开关单独对照，避免把日志负担算进常态基线。参见 [Android Developers 的 Compose 系统跟踪示例](https://developer.android.com/codelabs/jetpack-compose-performance)。

### 人工复现清单

- 打开主聊天页的同一条长 Run，等结束后保持所有过程段从未展开。先在一条长气泡内部拖动，再跨消息边界缓拖与甩动，向上后原路返回。记下卡顿在气泡中间、入屏边缘还是手指松开之后。
- 回到同一段，打开一个过程段，再展开有长内容的步骤，收起整个过程段后原路滑动。与从未打开时同位置对照。观察展开首帧、缓收及回屏是否抖动，报告哪一层曾打开。
- 用相同路径对比 Markdown 开/关。若只有正在生成时卡，另记当时状态是思考、工具还是正文增长，以及是否启用显示脚本。Markdown 开关也改变文字和布局，结果只用作缩小取证范围。
- 预期历史滚动时文字和气泡稳定，收起后读位不瞬跳，流式增长只在跟随区贴底。遇到异常记录构建类型、刷新率、卡在第几段或什么块附近，以及是停顿后继续、内容突然换样式、还是位置被推移。用户操作界面，机器侧相关帧与日志用于归因。

本次交付为源码审计。现有证据足以定位各路径何时工作及其线程归属，具体设备上的首要瓶颈仍待上述对照取证。
