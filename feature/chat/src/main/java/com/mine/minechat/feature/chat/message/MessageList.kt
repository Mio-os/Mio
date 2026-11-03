package com.mine.minechat.feature.chat.message

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

/**
 * 消息列表：按序渲染各消息气泡；等待首响应期的转圈住在末尾锚点 item 内（首字符到 shrink 缓收，
 * [GeneratingIndicator]）；生成中且「消息生成头像涌动」开关开启时，末尾流式助手消息的头像花边旋转涌动。
 * [versions] 为每个消息 id → 同轮全部版本 id；[onRegenerate]/[onSwipeVersion] 透传给气泡操作行。
 * [skin] = 换肤上下文柄（脚本表 + 指纹 + 快照仓，ChatScreen 一次装配），逐条按**显示深度**
 * （从最新往回数，最新 = 0，ST script.js:1806）派发给气泡；[macroEvaluator] = 换肤期宏求值
 * 上下文（稳定实例透传，上下文值指纹入缓存键，见 DisplayMacroEvaluator KDoc）。
 * [sessionId] + [savedScroll] 实现会话维度滚动位置记忆（像素级 index+offset 对；离开时贴底 =
 * [SavedScroll.Bottom] 哨兵，切回直接收敛式钉底）：[savedScroll] 由上层持有（跨 AnimatedContent 切换存活），
 * **Phase 3 起其实现为 [SavedScrollStore]**（内存表 + 只记最后所在会话的落盘）。
 *
 * 滚动架构 = **单写者**：一切程序滚动意图（会话定位 / 结构落底 / 逐字钉底 /
 * 显式回底 / 键盘补偿）一律以 [ScrollCommand] 排进 [ScrollDirector] 串行队列，由它独家执行；
 * 本文件只声明意图、判定跟随态（[FollowStateObserver]）与记录位置（只读），零直接滚动调用
 * （另经 [LocalRenderCommitTick] 向正文渲染层下发渲染提交脉冲，作逐字钉底的点火源之一）。
 * ⚠ **六个滚动副作用已移出本文件**→ [MessageListScrollEffects]：
 * 那里的**声明序 = 执行序**（含 `positioned` 闸：恢复效应跑过之前不写回，否则首个非空帧的空
 * `layoutInfo` 会写一枚 `Bottom` 把刚 seed 的位置冲掉 = 「切回被拽到底」的根因）。
 * 阶段 5：分页接线（[hasOlder] / [onLoadOlder]，意图⑤ 预取）同迁该文件，本件只做透传。
 * ④ B批拆包：主件只留状态基建 + 副作用声明序；列表壳（CompositionLocal 下发 + LazyColumn +
 * FAB）拆 [MessageListBody]，条目 DSL 拆 [messageItems]（LazyListScope 扩展，非组合函数）。
 * **（#31）**：壳体连 [rememberJumpFabVisible] 一并搬至 `MessageListBody.kt`（本件撞 300 硬限），
 * 并新增翻面落位原语 [ListAnchor]（列表级构造、经 LocalListAnchor 下发）。**二十拍翻面
 * 退役**：落位职责全链拆除，ListAnchor 瘦身为读位意图上报通道（见其 KDoc）。
 */
// 列表底部在输入框上方额外留白（最后一条消息停在输入框上方 32dp）；
// internal 而非 private：列表壳拆出 MessageListBody.kt 后两处消费（本件贴底锚线 / 壳体 contentPadding.bottom）
internal val listBottomSpacingAboveInput = 32.dp
// 列表末尾锚点（5dp 占位项）：保证「滚到底」有稳定末项落点（对齐 MR ScrollBottomKey）
private val scrollBottomAnchorSize = 5.dp
// 等待转圈缓收时长（ui-rules.md §3.9）：转圈瞬消 = 内容收缩单帧 clamp 下沉；缓收把下沉摊平成 ~3px/帧
private const val GeneratingIndicatorExitMillis = 300
// 生成结束后保底高度的收回时长：残留空隙瞬裁 = 又一次「顶边下沉」；按 §3.9 摊开缓收
private const val SlackReleaseMillis = 200

@Composable
fun MessageList(
    messages: List<ChatMessage>,
    generating: Boolean,
    awaitingFirstToken: Boolean = false,
    // 轮间等待（工具循环）：与首响等待同款转圈；分开传是因为滚动意图③只认首响等待的上升沿
    awaitingRound: Boolean = false,
    // #65 M2：流程 Run 当前节点名（转圈旁显示；null = 非流程）
    flowNode: String? = null,
    // 阶段 5 分页：更早的页还没驻留（顶部预取该继续往上翻）；onLoadOlder = 拼接更早一页（上层读回全链后只换窗口）
    hasOlder: Boolean = false,
    onLoadOlder: () -> Unit = {},
    versions: Map<String, List<String>>,
    skin: DisplaySkinHandle? = null,
    macroEvaluator: DisplayMacroEvaluator? = null,
    onRegenerate: (String) -> Unit,
    onSwipeVersion: (String, Int) -> Unit,
    onDelete: (String) -> Unit,
    onEdit: (String, String) -> Unit,
    modifier: Modifier = Modifier,
    innerPadding: PaddingValues = PaddingValues(0.dp),
    config: MessageDisplayConfig = MessageDisplayConfig(),
    sessionId: String? = null,
    savedScroll: SavedScrollStore? = null,
    // 悬浮顶栏内衬：只推后首项起点、不缩容器视口（语义见 MessageListBody KDoc）
    contentTopInset: Dp = 0.dp,
) {
    // L3 预组合窗口回退现场：foundation 1.13.0-alpha01 的 rememberLazyListState(prefetchStrategy =
    // LazyListPrefetchStrategy(3)) 实测整列表无法滚动（alpha 实验 API 缺陷），已摘除；待 foundation 稳定版再评估
    val listState = rememberLazyListState()
    val sid = sessionId.orEmpty()

    // 单写者基建：触摸标志（被动观察）+ 跟随判定态 + 滚动总指挥（串行执行一切滚动指令）
    val touchFlag = remember { ListTouchFlag() }
    val followState = remember(listState) { FollowState() }
    val director = rememberScrollDirector(listState, followState, touchFlag)
    // 收缩保底高度（2026-10-29 用户令「顶边一格不许动，只许从底往上闭合」）：
    // 框闭合时气泡变矮，LazyList 会把 scrollPosition 夹回新 max ⇒ 内容整体下挪 ⇒ 框顶下沉。
    // 唯一正解 = 让气泡**报告的高度**在收缩期不缩：多出的那段透明留在底部，等正文长回来原价赎回。
    val collapseSlack = remember(listState) { CollapseSlack() }
    // 末条气泡换代（新消息 / 换会话）⇒ 硬复位，旧下限不串到新气泡
    LaunchedEffect(messages.lastOrNull()?.id) { collapseSlack.reset() }
    // 生成结束把保底**平滑**收回（缓收）：残留空隙若瞬裁 = 又一次下沉；按 §3.9 摊到 ~200ms。
    val floorRelease by animateFloatAsState(
        targetValue = if (generating) 1f else 0f,
        animationSpec = tween(SlackReleaseMillis),
        label = "collapseSlackRelease",
    )
    // 上报口：自动闭合意图给 thinking 卡，气泡实测高给保底器（保底只在流式末条生效）
    val bubbleFloorPx = collapseSlack.floorPx * floorRelease
    val listAnchor = remember(director, collapseSlack) {
        ListAnchor(
            onUserReading = { director.send(ScrollCommand.UserReading) },
            onCollapse = { collapseSlack.arm() },
            onBubbleHeight = { collapseSlack.onBubbleHeight(it) },
        )
    }
    // 渲染提交脉冲：正文渲染层（MarkdownText 的 artifact 回灌）打点 → 跟随观察器的钉底点火源，
    // 让「高度真正落地」与「钉底电平」同一拍（见 RenderCommitTick KDoc）
    val renderTick = remember { RenderCommitTick() }

    // 贴底锚线与带宽（锚线 = 视口底 - 底部 contentPadding，与 LazyColumn contentPadding.bottom 同式）：
    // 记录器贴底判定 / 跟随观察器 / 回底 FAB 三处共用
    val density = LocalDensity.current
    val bottomPaddingPx = with(density) {
        (Dimens.spacingL + listBottomSpacingAboveInput + innerPadding.calculateBottomPadding()).toPx()
    }
    // 全部滚动副作用（记录 / IME 补偿+运动窗 / 意图① 定位 / 意图② 结构落底 / 意图③ 发送回底 / 意图④ 前置合流）
    // 整体移出本文件：**声明序 = 执行序**的时序契约随迁，见 [MessageListScrollEffects]。
    // 调用点位置与原「记录效应」处一字不差 ⇒ 各效应之间、以及与下方 [FollowStateObserver] 的相对顺序不变。
    MessageListScrollEffects(
        listState = listState, sid = sid, messageCount = messages.size,
        savedScroll = savedScroll, director = director, followState = followState,
        bottomPaddingPx = bottomPaddingPx, awaitingFirstToken = awaitingFirstToken,
        generating = generating, liveParts = messages.lastOrNull()?.parts,
        hasOlder = hasOlder, onLoadOlder = onLoadOlder,
    )

    // 意图④ 生成中逐字钉底：跟随态观察器纯判定（脱离/回归/生成结束复位），点火时发 Pin 指令进串行队列。
    // 点火三源（parts 增量 / 渲染提交脉冲 / 底边越过锚线）与两轮事故教训见 [FollowStateObserver] KDoc；
    // 执行侧另有二次闸 + 手势取消观察哨（[ScrollDirector]）
    FollowStateObserver(
        listState = listState, followState = followState,
        messages = messages, generating = generating,
        bottomPaddingPx = bottomPaddingPx, touchFlag = touchFlag, renderTick = renderTick,
        onPin = { director.send(ScrollCommand.Pin) },
    )

    // 「回到底部」FAB：显隐判定见 [rememberJumpFabVisible]，点击 = 显式回底指令（恢复跟随 + 收敛落底）
    val fabVisible = rememberJumpFabVisible(listState, bottomPaddingPx, generating, followState)

    MessageListBody(
        listState = listState, touchFlag = touchFlag,
        innerPadding = innerPadding, contentTopInset = contentTopInset,
        renderTick = renderTick, listAnchor = listAnchor,
        fabVisible = fabVisible, onJumpToBottom = { director.jumpToBottom() },
        modifier = modifier,
    ) {
        messageItems(
            messages = messages, versions = versions,
            generating = generating, awaitingFirstToken = awaitingFirstToken, awaitingRound = awaitingRound,
            flowNode = flowNode,
            config = config, skin = skin, macroEvaluator = macroEvaluator,
            onRegenerate = onRegenerate, onSwipeVersion = onSwipeVersion,
            onDelete = onDelete, onEdit = onEdit,
            bubbleFloorPx = bubbleFloorPx,
            listAnchor = listAnchor,
        )
    }
}

/**
 * 条目 DSL：
 * 消息气泡（含显示深度 / 头像涌动 / 流式 chrome 门控）+ 末尾滚动锚点（等待转圈同居、首字符到缓收）。
 */
private fun LazyListScope.messageItems(
    messages: List<ChatMessage>,
    versions: Map<String, List<String>>,
    generating: Boolean,
    awaitingFirstToken: Boolean,
    awaitingRound: Boolean,
    flowNode: String?,
    config: MessageDisplayConfig,
    skin: DisplaySkinHandle?,
    macroEvaluator: DisplayMacroEvaluator?,
    onRegenerate: (String) -> Unit,
    onSwipeVersion: (String, Int) -> Unit,
    onDelete: (String) -> Unit,
    onEdit: (String, String) -> Unit,
    bubbleFloorPx: Float = 0f,
    listAnchor: ListAnchor? = null,
) {
    // 头像涌动：仅命中「正在流式生成的末尾助手消息」（流式回复经 withLive 叠加恒在列表末尾）
    val lastMessageId = messages.lastOrNull()?.id
    itemsIndexed(messages, key = { _, message -> message.id }) { index, message ->
        MessageBubble(
            message = message,
            versions = versions[message.id],
            onRegenerate = onRegenerate,
            onSwipeVersion = onSwipeVersion,
            onDelete = onDelete,
            onEdit = onEdit,
            config = config,
            skin = skin,
            macroEvaluator = macroEvaluator,
            // 显示深度：从最新往回数，最新 = 0（ST script.js:1806；≠ prompt 语境最新 = 1）
            depth = messages.size - index - 1,
            surging = generating && config.avatarSurge &&
                message.role == ChatRole.Assistant && message.id == lastMessageId,
            // 流式中的末条（不限角色：用户消息短暂成末条的窗口被发送期发射粒度天然避开——占位与
            // generating 同拍落屏）：操作行+统计行换装同构占位（甲案 2026-11-02 高度恒定），生成
            // 结束同帧换回真行——收尾底边零位移，机制见 MessageBubble 行组注释
            streaming = generating && message.id == lastMessageId,
            // 末条气泡：实测高上报（保底器的取样源）+ 高度保底（顶边钉死的物理承载）
            onMeasuredHeight = if (message.id == lastMessageId) {
                { px -> listAnchor?.reportBubbleHeight(px) }
            } else {
                null
            },
            heightFloorPx = if (message.id == lastMessageId) bubbleFloorPx else 0f,
        )
    }
    // 列表末尾锚点 + 等待转圈同居一个**常驻** item：
    // 旧形态（转圈独立 item、首字符到瞬删）+ 消息瞬插 = 测端 clamp 下沉与插入 settle 上拽的两步回弹
    // （用户目视「下沉一下再弹回」）。改常驻后：首字符到 → 转圈在本 item 内 shrink 缓收（下沉摊平，
    // 接收期旋转由胶囊描边接管）；生成结束本 item 收回纯锚点态，零结构变化。enter = None：发送瞬间
    // 的出现保持即时形态（与意图③ 回底滚动同拍吸收，不引入新入场节奏）。
    // slack 同住本 item：垫高与转圈共处末尾，结构恒定（不新增 item ⇒ 下标坐标系不变）。
    item(key = "scroll-bottom") {
        Column {
            AnimatedVisibility(
                // 首响等待 || 轮间等待（工具循环：工具跑完 → 下一轮首 delta，含轮间压缩耗时）
                // || #65 流程节点进度（#64 P6：首字到达后 awaitingFirstToken 由内核熄灭——FLOW 期间
                //    转圈行由 flowNode 接管，继续显示当前节点名直至 run 终局）
                visible = awaitingFirstToken || awaitingRound || flowNode != null,
                enter = EnterTransition.None,
                exit = shrinkVertically(tween(GeneratingIndicatorExitMillis)) +
                    fadeOut(tween(GeneratingIndicatorExitMillis)),
            ) {
                GeneratingIndicator(flowNode)
            }
            // 末尾锚点（5dp 占位项）保证「滚到底」有稳定末项落点。
            Spacer(Modifier.height(scrollBottomAnchorSize))
        }
    }
}

@Preview(showBackground = true, heightDp = 600)
@Composable
private fun MessageListPreview() {
    MineChatTheme {
        MessageList(
            messages = listOf(
                ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("你好，帮我分析这段代码"))),
                ChatMessage(
                    "a1", ChatRole.Assistant,
                    listOf(
                        ChatMessagePart.Thinking("先读代码……"),
                        ChatMessagePart.Text("这段代码的问题是……"),
                    ),
                ),
            ),
            generating = true,
            awaitingFirstToken = true,
            versions = mapOf("a1" to listOf("a1", "a2", "a3")),
            onRegenerate = {},
            onSwipeVersion = { _, _ -> },
            onDelete = {},
            onEdit = { _, _ -> },
        )
    }
}
