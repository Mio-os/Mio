package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.PaddingValues
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import com.mine.minechat.feature.chat.message.parts.richtext.LocalPreparedMarkdownWindow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.minechat.core.domain.session.AgentRetry
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.MessageSource
import com.mine.minechat.core.model.log.ProbeGate
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.chat.voice.LocalTtsPlayback
import kotlinx.coroutines.launch
import com.mine.minechat.feature.chat.component.LocalDepartureRead
// 消息列表（正向布局 + 跟随态机，2026-11-09 弃 reverseLayout 重写）：新内容在底、锚定边 = 首可见项顶边
// ⇒ 读位物理冻结零机器；跟随 = 主动贴底（增长/IME/新消息按探出量补滚，晚到的只有新内容）。
// 首帧即就位（无事后追打）、程序滚动只有显式意图 + 跟随钉底。保留产品语义：savedScroll 会话位置记忆、
// foldHeld 完成折盒延后、MessageListBody 壳（读位通道下发 + FAB）。
// 列表底部在输入框上方额外留白（最后一条消息停在输入框上方 32dp）
internal val listBottomSpacingAboveInput = 32.dp

// 底锚线 contentPadding（Body 布局与 Effects 锚线读数两处同源；锚线 = 视口底 − 此值）
internal fun bottomAnchorPadding(inner: PaddingValues): Dp =
    Dimens.spacingL + listBottomSpacingAboveInput + inner.calculateBottomPadding()

@Composable
fun MessageList(
    messages: List<ChatMessage>,
    generating: Boolean,
    awaitingFirstToken: Boolean = false,
    awaitingRound: Boolean = false,
    flowNode: String? = null,
    // 瞬态重试态（内核 KernelLive.retry 直投）：转圈旁显「正在重试 n/m · 原因」
    retrying: AgentRetry? = null,
    hasOlder: Boolean = false,
    newerCount: Int = 0,
    loadingOlder: Boolean = false,
    onLoadPage: (Boolean) -> Unit = {},
    onWarmPages: (Boolean) -> Unit = {},
    onJumpToLatest: () -> Unit = {},
    versions: Map<String, List<String>>,
    skin: DisplaySkinHandle? = null,
    macroEvaluator: DisplayMacroEvaluator? = null,
    onRegenerate: (String) -> Unit,
    onSwipeVersion: (String, Int) -> Unit,
    onDelete: (String) -> Unit,
    onEdit: (String, String) -> Unit,
    onExpandEdit: ((String, String) -> Unit)? = null,
    modifier: Modifier = Modifier,
    innerPadding: PaddingValues = PaddingValues(0.dp),
    config: MessageDisplayConfig = MessageDisplayConfig(),
    sessionId: String? = null,
    savedScroll: SavedScrollStore? = null,
    contentTopInset: Dp = 0.dp,
    readOnly: Boolean = false,
    restoreCold: Boolean = false,
) {
    val density = LocalDensity.current
    val sid = sessionId.orEmpty()
    val interaction = remember(sid, readOnly) { if (readOnly) null else MessageInteractionState() }
    if (interaction != null) KeepInlineSelectionOnCurrentMessage(interaction, messages)
    val prepared = LocalPreparedMarkdownWindow.current
    val departure = LocalDepartureRead.current
    val saved = remember(sid) { if (departure == null) savedScroll?.get(sid) else departure.resolve(messages) }
    val anchorDataIndex = saved?.dataIndexOf(messages)
    val anchor = anchorDataIndex?.let(messages::get)
    val restoredPages = rememberRestoredBodyPages(sid, saved?.block, anchor, anchor?.id?.let(prepared::get), config)
    val restoreBlock = restoredPages?.block
    val restoredSlices = restoredPages?.slices().orEmpty()
    val width = LocalConfiguration.current.screenWidthDp
    val readOffset = if (restoreBlock != null) {
        if (restoreBlock.width == width && restoreBlock.fontScale == density.fontScale &&
            restoreBlock.density == density.density
        ) restoreBlock.offset else 0
    } else if (anchorDataIndex != null) saved?.offset ?: 0 else 0
    val positions = remember { BodyReadPositions() }
    val coldTail = restoreCold && newerCount == 0 && anchorDataIndex == null
    val plannedRows = rememberMessageReadRows(
        sid, messages, saved?.anchorId, restoredSlices, generating && newerCount == 0,
        config.latexEnabled, config.markdownEnabled && (prepared.isNotEmpty() || skin?.scripts.isNullOrEmpty()), coldTail,
    )
    val readIndex = anchorDataIndex?.let { index ->
        plannedRows.indexOfFirst { it.index == index && (restoreBlock == null || it.slice?.restore == restoreBlock) }
    }
    val departedRow = remember(departure, plannedRows) {
        departure?.takeIf { it.position.anchorId == saved?.anchorId }?.let { read -> plannedRows.indexOfFirst { it.key(messages) == read.rowKey } }?.takeIf { it >= 0 }
    }
    val initial = if (departedRow != null && departure != null) InitialMessageListPosition(departedRow, departure.rowOffset)
        else initialMessageListPosition(plannedRows.size, readIndex, readOffset, coldTail)
    val listState = if (restoreCold) {
        remember(sid) { LazyListState(initial.index, initial.offset) }
    } else {
        rememberLazyListState(initial.index, initial.offset)
    }
    val pageMotion = remember(listState) { PageRowMotion() }
    val pageWindow = rememberPageRowWindow(plannedRows, messages, listState, pageMotion, newerCount)
    val rows = pageWindow.rows
    if (config.markdownEnabled && prepared.isEmpty()) {
        PreheatSkinnedBodyWindow(listState, messages, rows, skin, macroEvaluator?.contextStamp.orEmpty(), config.latexEnabled, newerCount, generating)
    }
    val scope = rememberCoroutineScope()
    val followState = remember {
        FollowState(
            detachBandPx = with(density) { FollowBandDp.toPx() },
            attachBandPx = with(density) { AttachBandDp.toPx() },
        ).also {
            if (anchorDataIndex != null && departure != null) it.restoreRead(departure.following)
            else if (anchorDataIndex != null) it.startDetached()
        }
    }
    val touchFlag = remember { ListTouchFlag() }
    val ttsController = LocalTtsPlayback.current
    val ttsState = ttsController?.state?.collectAsStateWithLifecycle()?.value

    val probeSlot = if (ProbeGate.ON) remember { ChatScrollProbe.nextSlot() } else 0
    if (ProbeGate.ON) {
        ChatScrollProbe.ev("restore", slot = probeSlot) {
            "saved=${saved?.let { if (it.anchorId.isEmpty()) "Bottom" else "${it.anchorId.takeLast(6)}:${it.offset}" } ?: "null"} " +
                "anchorIdx=$anchorDataIndex initIdx=${initial.index} initOff=${initial.offset} " +
                "size=${messages.size} part=${restoreBlock?.part} block=${restoreBlock?.ordinal} mode=${if (anchorDataIndex != null) "D" else "F"}"
        }
        SideEffect { ChatScrollProbe.ev("ML重组", slot = probeSlot) }
        DisposableEffect(Unit) { onDispose { ChatScrollProbe.ev("slot销毁", slot = probeSlot) } }
    }

    // 读位计数（仅供折盒延后）+ 外层显式滚动世代（内层预览恢复跟尾的信号）
    val readingState = remember { ReadingState() }
    var followEpoch by remember { mutableStateOf(0) }
    var jumpPending by remember { mutableStateOf(false) }
    LaunchedEffect(newerCount) {
        if (jumpPending && newerCount == 0) {
            jumpPending = false
            followState.follow()
            listState.scrollOrYield { scrollToItem(listState.layoutInfo.totalItemsCount) }
        }
    }
    val bottomPaddingPx = with(density) { bottomAnchorPadding(innerPadding).toPx() }
    val latestBottomPaddingPx by rememberUpdatedState(bottomPaddingPx)
    val listAnchor = remember(listState, followState) {
        ListAnchor(
            onFollowEpoch = { followEpoch },
            onReadingStart = readingState::add,
            onReadingEnd = { readingState.remove(it) },
            onIsReading = { readingState.isReading },
            onExpansionStart = { currentHeightPx ->
                listState.layoutInfo.lastItemOverhangPx(latestBottomPaddingPx)?.let { overhang ->
                    followState.beginExpansion(overhang, currentHeightPx)
                }
            },
        )
    }

    // 完成折盒延后（D2）：生成刚结束且用户还在读时推迟折盒，读位一结束立即放行。
    var foldHeld by remember(messages.lastOrNull()?.id) { mutableStateOf(false) }
    LaunchedEffect(generating) {
        if (generating) foldHeld = false else foldHeld = readingState.isReading
    }
    LaunchedEffect(readingState.isReading) {
        if (!readingState.isReading) foldHeld = false
    }

    // 过程折叠由完全展开后的高度决定跟随，其他阅读入口沿用显式脱离。
    LaunchedEffect(readingState.requestsDetach) {
        if (readingState.requestsDetach) followState.startDetached()
    }

    // 全部滚动副作用（跟随态 + 主动钉底 / 记录 / 新消息 / 预取）——回底只挂用户显式意图
    val lastMessage = messages.lastOrNull()
    ChatScrollProbe.padding(bottomPaddingPx)
    MessageListScrollEffects(
        listState = listState, followState = followState, touchFlag = touchFlag,
        sid = sid, savedScroll = savedScroll, probeSlot = probeSlot,
        bottomPaddingPx = bottomPaddingPx,
        lastMessageId = lastMessage?.id,
        // 用户发送判据：末条为用户行且来源 user（程序化轮的 schedule/goal/子代理行不算发送）
        lastIsUserSend = lastMessage != null &&
            lastMessage.role == ChatRole.User && lastMessage.source == MessageSource.USER,
        hasNewer = newerCount > 0 || pageWindow.hasRemainingNewerRows, positions = positions, messages = messages, rows = rows, restoredPosition = saved,
    )

    // 等待指示器（末条下方的零高度浮层）：首响/轮间/流程节点任一为真 ⇒ 亮起。
    // 末条可渲染消息是「事件触发卡」时由触发卡自身表达等待态（程序化轮）⇒ 指示器项不重复显示。
    val lastRenderable = messages.lastOrNull { it.parts.isNotEmpty() }
    val suppressIndicator = lastRenderable != null &&
        lastRenderable.role == ChatRole.User && lastRenderable.source != MessageSource.USER
    val flowRuns = com.mine.minechat.feature.chat.component.LocalFlowRuns.current.value
    val flowRunsByMessage = remember(flowRuns, messages) {
        com.mine.minechat.feature.chat.component.flowRunsByMessage(flowRuns, messages)
    }
    val flowInProgress = flowRunsByMessage.values.any { it.status == com.mine.minechat.core.model.FlowExecutionStatus.RUNNING }
    val awaiting = !suppressIndicator && (!flowInProgress || retrying != null) &&
        (awaitingFirstToken || awaitingRound || flowNode != null)
    val awaitingRetry = retrying?.let { retryLabel(it.attempt, it.maxAttempts, it.reason) }

    // content lambda 驻留（键 = 真正进条目的输入）：MessageList 域内其余状态翻转（读位起落/跟随翻转）
    // 不再重建 itemProvider ⇒ 可见项零重组合；键判等同值即命中（值语义，compose_stability.conf 同口径）
    val listContent: LazyListScope.() -> Unit = remember(
        messages, versions, generating, newerCount, rows,
        config, skin, macroEvaluator, ttsController, ttsState,
        onRegenerate, onSwipeVersion, onDelete, onEdit, foldHeld,
        awaiting, flowNode, awaitingRetry, flowRunsByMessage, readOnly,
    ) {
        {
            messageItems(
                messages = messages, versions = versions, sessionId = sid,
                generating = generating && newerCount == 0, newerCount = newerCount,
                rows = rows, pages = restoredPages, pageScope = scope,
                config = config, skin = skin, macroEvaluator = macroEvaluator,
                onRegenerate = onRegenerate, onSwipeVersion = onSwipeVersion,
                onDelete = onDelete, onEdit = onEdit, onExpandEdit = onExpandEdit,
                foldHold = foldHeld,
                ttsController = ttsController,
                ttsState = ttsState,
                awaiting = awaiting && newerCount == 0,
                awaitingNode = flowNode,
                awaitingRetry = awaitingRetry,
                probeSlot = probeSlot,
                flowRunsByMessage = flowRunsByMessage,
                readOnly = readOnly,
            )
        }
    }

    MessageListBody(
        listState = listState,
        innerPadding = innerPadding, contentTopInset = contentTopInset,
        listAnchor = listAnchor, touchFlag = touchFlag,
        followState = followState, probeSlot = probeSlot, positions = positions,
        rows = rows, coldTail = coldTail, pageMotion = pageMotion, pagePending = pageWindow.pending,
        hasOlder = hasOlder, hasNewer = newerCount > 0, loadingOlder = loadingOlder, onLoadPage = onLoadPage,
        onWarmPages = { earlier ->
            onWarmPages(earlier)
            restoredPages?.warm(scope, earlier)
        },
        onJumpToBottom = {
            ChatScrollProbe.ev("fab onClick")
            followEpoch++ // 内层预览恢复跟尾
            followState.follow()
            scope.launch {
                if (newerCount > 0) {
                    jumpPending = true
                    onJumpToLatest()
                } else listState.scrollOrYield { scrollToItem(listState.layoutInfo.totalItemsCount) }
            }
        },
        modifier = modifier,
        interaction = interaction,
        content = listContent,
    )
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
