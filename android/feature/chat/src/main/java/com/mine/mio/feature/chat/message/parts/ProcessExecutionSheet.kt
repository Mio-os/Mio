package com.mine.mio.feature.chat.message.parts

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.R as DesignR
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.MioDivider
import com.mine.mio.core.designsystem.component.MioModalBottomSheet
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.colorSwatchSurface
import com.mine.mio.core.designsystem.theme.style.mioMotion
import com.mine.mio.core.designsystem.theme.style.mioSpring
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.component.InertSheetDragHandle
import com.mine.mio.feature.chat.message.LocalListAnchor
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.parts.richtext.LocalContentDocumentKey
import com.mine.mio.feature.chat.message.resolveTurnSheetState
import com.mine.mio.feature.chat.message.scrollOrYield
import com.mine.mio.feature.chat.message.triggerIconOf
import com.mine.mio.feature.chat.message.triggerTitleResOf
import com.mine.mio.feature.chat.pipeline.PreparedChatContent
import kotlinx.coroutines.flow.StateFlow

private val ProcessRowMinHeight = 48.dp

internal const val ProcessExecutionSheetTag = "process-execution-sheet"
internal const val ProcessExecutionSheetListTag = "process-execution-sheet-list"

// 会话切换时的执行过程抽屉保活规则：懒创建空聊天原地转正（null -> realSessionId）保持打开，跨真实会话切换自动清零。
internal fun resolveSheetMessageAfterSessionChange(
    currentMessageId: String?,
    previousSessionId: String?,
    nextSessionId: String?,
): String? = when {
    previousSessionId == nextSessionId -> currentMessageId
    previousSessionId == null -> currentMessageId
    else -> null
}

private const val SheetHeightFraction = 0.95f
private val SheetStepGap = 2.dp
private val SheetStatusDotSize = 8.dp
private val SheetDividerThickness = 0.5.dp
private val ProseMarkerLeadDividerWidth = 20.dp
private val ProseMarkerIconSize = 14.dp
private const val SheetDividerAlpha = 0.55f
private const val SheetPulseMinAlpha = 0.35f
private const val SheetPulseDurationMs = 900

// 仅在抽屉打开时挂载的宿主：按 messageId 实时追踪 preparedPagesFlow，流式期间新步骤自动入列。
@Composable
internal fun ProcessExecutionSheetHost(
    messageId: String,
    sessionId: String?,
    generating: Boolean,
    preparedPagesFlow: StateFlow<Map<String, PreparedChatContent>>,
    displayConfig: MessageDisplayConfig,
    onDismiss: () -> Unit,
    sessionLoading: Boolean = false,
) {
    val preparedPages by preparedPagesFlow.collectAsStateWithLifecycle()
    val slotKey = sessionId.orEmpty()
    val primaryPage = preparedPages[slotKey]
    val fallbackPage = preparedPages[""]?.takeIf {
        sessionId != null && it.messages.any { msg -> msg.id == messageId }
    }
    val page = when {
        primaryPage?.messages?.any { it.id == messageId } == true -> primaryPage
        fallbackPage != null -> fallbackPage
        else -> primaryPage
    }
    val activeMessages = page?.messages?.takeIf { it.any { m -> m.id == messageId } }
    if (activeMessages == null) {
        // 冷恢复 / 预热槽位尚未落位期间等待页面到齐，仅在非加载态且页面已就绪仍查无该消息时自动关闭。
        if (!sessionLoading && page != null) {
            LaunchedEffect(messageId) { onDismiss() }
        }
        return
    }
    val preparedBodies = page.bodies
    val newerCount = page.newerCount
    val turnSheet = remember(activeMessages, preparedBodies, messageId, generating, newerCount, displayConfig) {
        resolveTurnSheetState(
            messages = activeMessages,
            preparedMessages = preparedBodies,
            targetMessageId = messageId,
            generating = generating,
            newerCount = newerCount,
            config = displayConfig,
        )
    }
    if (turnSheet == null) {
        if (!sessionLoading) {
            LaunchedEffect(messageId) { onDismiss() }
        }
        return
    }

    ProcessExecutionSheet(
        messageId = turnSheet.turnHeadMessageId,
        timeline = turnSheet.timeline,
        isLiveStreaming = turnSheet.isLiveStreaming,
        config = displayConfig,
        onDismiss = onDismiss,
    )
}

// Material 3 1.5 原生执行过程底抽屉（50% → 95% 两段吸附）：
// - 严禁嵌套第二层 ModalBottomSheet，全部思考与工具参数/结果/diff/回显图经 FoldStepItem 行内展开；
// - contentWindowInsets = WindowInsets(0) 贯通手势条，底部安全区仅加在内层 LazyColumn contentPadding；
// - 原生 Predictive Back（shouldDismissOnBackPress = true），外层零手动 BackHandler。
@Composable
internal fun ProcessExecutionSheet(
    messageId: String,
    timeline: AssistantProcessTimeline,
    isLiveStreaming: Boolean,
    config: MessageDisplayConfig = MessageDisplayConfig(),
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.PartiallyExpanded,
        enabledValues = setOf(
            SheetValue.Hidden,
            SheetValue.PartiallyExpanded,
            SheetValue.Expanded,
        ),
    )

    MioModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0) },
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = true),
    ) {
        ProcessExecutionSheetContent(
            messageId = messageId,
            timeline = timeline,
            isLiveStreaming = isLiveStreaming,
            config = config,
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(SheetHeightFraction),
        )
    }
}

@Composable
internal fun ProcessExecutionSheetContent(
    messageId: String,
    timeline: AssistantProcessTimeline,
    isLiveStreaming: Boolean,
    config: MessageDisplayConfig = MessageDisplayConfig(),
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    var autoFollow by remember(messageId) { mutableStateOf(isLiveStreaming) }
    val detachOnManualUpScroll = remember(messageId) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 0f) {
                    autoFollow = false
                }
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(isLiveStreaming) {
        if (!isLiveStreaming) autoFollow = false
    }
    LaunchedEffect(isLiveStreaming, autoFollow, timeline.entries.size) {
        if (isLiveStreaming && autoFollow && timeline.entries.isNotEmpty()) {
            listState.scrollOrYield {
                animateScrollToItem(timeline.entries.lastIndex)
            }
        }
    }

    val sheetConfig = remember(config) { config.copy(hazeState = null) }
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Column(modifier = modifier.testTag(ProcessExecutionSheetTag)) {
        InertSheetDragHandle()
        ProcessSheetHeader(
            timeline = timeline,
            isLiveStreaming = isLiveStreaming,
        )
        // 抽屉内行内展开绝不牵连底层主聊天列表的 LocalListAnchor 读位状态。
        CompositionLocalProvider(LocalListAnchor provides null) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag(ProcessExecutionSheetListTag)
                    .nestedScroll(detachOnManualUpScroll),
                contentPadding = PaddingValues(
                    start = Dimens.pageSideInset,
                    end = Dimens.pageSideInset,
                    top = Dimens.spacingM,
                    bottom = navBarBottom + Dimens.spacingL,
                ),
            ) {
                if (timeline.entries.isEmpty()) {
                    item(key = "empty", contentType = "empty") {
                        EmptyStateHint(
                            text = stringResource(DesignR.string.common_empty),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = Dimens.spacingXl),
                        )
                    }
                } else {
                    itemsIndexed(
                        items = timeline.entries,
                        key = { _, entry -> entry.key },
                        contentType = { _, entry ->
                            when (entry) {
                                is ProcessTimelineEntry.Step -> "step"
                                is ProcessTimelineEntry.ProseMarker -> "prose_marker"
                                is ProcessTimelineEntry.EventMarker -> "event_marker"
                            }
                        },
                    ) { index, entry ->
                        when (entry) {
                            is ProcessTimelineEntry.Step -> {
                                CompositionLocalProvider(
                                    LocalContentDocumentKey provides "$messageId:process:${entry.key}",
                                ) {
                                    FoldStepItem(
                                        step = entry.step,
                                        stepIndex = index,
                                        stepKey = entry.key,
                                        config = sheetConfig,
                                        hazeState = null,
                                        timeline = timeline.entries.timelineLinksAt(index),
                                        topSpacing = if (index > 0) SheetStepGap else 0.dp,
                                    )
                                }
                            }
                            is ProcessTimelineEntry.ProseMarker -> {
                                ProcessProseMarkerRow(preview = entry.preview)
                            }
                            is ProcessTimelineEntry.EventMarker -> {
                                ProcessEventMarkerRow(entry = entry)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProcessSheetHeader(
    timeline: AssistantProcessTimeline,
    isLiveStreaming: Boolean,
) {
    val active = isLiveStreaming && timeline.hasRunningStep
    val instantMotion = LocalReducedMotion.current || MaterialTheme.mioMotion.paradigm == MotionParadigm.Instant
    val summary = processTimelineLabel(timeline)
    val dotShape = LocalMioStyleKit.current.tokens.shapes.pill
    val animateDot = active && !instantMotion && com.mine.mio.core.designsystem.component.LocalNavForeground.current
    val dotAlphaState = if (animateDot) {
        val transition = rememberInfiniteTransition(label = "sheetHeaderPulse")
        transition.animateFloat(
            initialValue = SheetPulseMinAlpha,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = SheetPulseDurationMs, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "sheetHeaderPulseAlpha",
        )
    } else {
        null
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.pageSideInset)
                .padding(bottom = Dimens.spacingM),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                Text(
                    text = stringResource(R.string.chat_process_sheet_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.textColors.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (active) {
                    Box(
                        modifier = Modifier
                            .size(SheetStatusDotSize)
                            .then(
                                if (dotAlphaState != null) {
                                    Modifier.graphicsLayer { alpha = dotAlphaState.value }
                                } else {
                                    Modifier
                                },
                            )
                            .surface(colorSwatchSurface(MaterialTheme.styleColors.colorScheme.primary), dotShape),
                    )
                    Text(
                        text = stringResource(R.string.chat_process_sheet_running),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.styleColors.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else if (timeline.hasFailedStep) {
                    Box(
                        modifier = Modifier
                            .size(SheetStatusDotSize)
                            .surface(colorSwatchSurface(MaterialTheme.textColors.danger), dotShape),
                    )
                    Text(
                        text = stringResource(R.string.chat_process_sheet_failed),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.textColors.danger,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (timeline.hasProcess) {
                Text(
                    text = summary,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.textColors.tertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        MioDivider(
            thickness = SheetDividerThickness,
            color = MaterialTheme.styleColors.colorScheme.outlineVariant.copy(alpha = SheetDividerAlpha),
        )
    }
}

// 交错回复（prose -> tool -> prose）在时间线中的轻量正文分隔标，无卡片嵌套。
@Composable
private fun ProcessProseMarkerRow(preview: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Dimens.spacingS),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        MioDivider(
            modifier = Modifier.width(ProseMarkerLeadDividerWidth),
            thickness = SheetDividerThickness,
            color = MaterialTheme.styleColors.colorScheme.outlineVariant.copy(alpha = SheetDividerAlpha),
        )
        Icon(
            imageVector = LocalMioIconPack.current.resolve(MioIconKey.ChatText),
            contentDescription = null,
            tint = MaterialTheme.textColors.tertiary,
            modifier = Modifier.size(ProseMarkerIconSize),
        )
        Text(
            text = "${stringResource(R.string.chat_process_prose_marker)} · $preview",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.textColors.tertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        MioDivider(
            modifier = Modifier.width(ProseMarkerLeadDividerWidth),
            thickness = SheetDividerThickness,
            color = MaterialTheme.styleColors.colorScheme.outlineVariant.copy(alpha = SheetDividerAlpha),
        )
    }
}

// 回合内折入事件（GOAL / SAME_RUN 回执）在抽屉内的行内可展开条目：>=48dp 触控热区、零嵌套弹窗、响应减动效、零信息丢失。
@Composable
internal fun ProcessEventMarkerRow(entry: ProcessTimelineEntry.EventMarker) {
    var expanded by remember(entry.key) { mutableStateOf(false) }
    val reducedMotion = LocalReducedMotion.current
    val title = stringResource(triggerTitleResOf(entry.source, entry.receiptPlacement))
    val hasBody = entry.body.isNotBlank()
    val expandStateDesc = if (expanded) "已展开" else "已收起"
    val markerShape = MaterialTheme.mioShapes.shapeFor(MaterialTheme.mioShapes.mediumCorner)
    val markerStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.DialogInset, null)
    val iconPack = LocalMioIconPack.current
    val expandSpec = mioSpring<IntSize>()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Dimens.spacingXs)
            .surface(markerStyle, markerShape)
            .clip(markerShape)
            .then(
                if (hasBody) {
                    Modifier
                        .semantics(mergeDescendants = true) {
                            role = Role.Button
                            stateDescription = expandStateDesc
                        }
                        .clickable { expanded = !expanded }
                } else {
                    Modifier
                },
            )
            .then(if (!reducedMotion) Modifier.animateContentSize(expandSpec) else Modifier)
            .heightIn(min = ProcessRowMinHeight)
            .padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingS),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            Icon(
                imageVector = iconPack.resolve(triggerIconOf(entry.source)),
                contentDescription = null,
                tint = MaterialTheme.styleColors.colorScheme.primary,
                modifier = Modifier.size(ProseMarkerIconSize),
            )
            Text(
                text = if (!expanded && entry.preview.isNotEmpty()) "$title · ${entry.preview}" else title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.textColors.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (hasBody) {
                Icon(
                    imageVector = iconPack.resolve(MioIconKey.ChevronRight),
                    contentDescription = null,
                    tint = MaterialTheme.textColors.tertiary,
                    modifier = Modifier
                        .size(ProseMarkerIconSize)
                        .rotate(if (expanded) 90f else 0f),
                )
            }
        }
        if (expanded && hasBody) {
            Text(
                text = entry.body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.secondary,
                modifier = Modifier.padding(top = Dimens.spacingS),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ProcessExecutionSheetContentPreview() {
    MioTheme {
        ProcessExecutionSheetContent(
            messageId = "a1",
            timeline = extractAssistantProcessTimeline(
                listOf(
                    ChatMessagePart.Thinking("先读取文件确认接口定义", createdAt = 1_000L, finishedAt = 2_800L),
                    ChatMessagePart.Tool("read_file", "{\"ok\":true}", arguments = "{\"path\":\"Main.kt\"}"),
                    ChatMessagePart.Text("已定位问题所在，准备补充测试。"),
                    ChatMessagePart.Tool("run_tests", "PASS", arguments = "{\"target\":\"chat\"}"),
                    ChatMessagePart.Text("修复完成。"),
                ),
            ),
            isLiveStreaming = false,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
