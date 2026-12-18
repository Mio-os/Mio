package com.mine.mio.feature.chat.composer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.motion.MioEaseOut
import com.mine.mio.core.designsystem.motion.pressScale
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.command.SlashCommand
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.message.parts.ChatPartsDimens
import com.mine.mio.feature.chat.message.parts.LiveProcessTarget
import com.mine.mio.feature.chat.message.parts.extractAssistantProcessTimeline
import com.mine.mio.feature.chat.message.parts.processTimelineIcon
import com.mine.mio.feature.chat.message.parts.processTimelineLabel
import com.mine.mio.feature.chat.message.parts.resolveLiveProcessTarget
import com.mine.mio.feature.chat.pipeline.PreparedChatContent
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.flow.StateFlow

internal const val LiveExecutionPillTag = "live-execution-pill"

// 右侧为右下角 FollowFab（end = 16dp + size = 40dp = 56dp）预留 20dp 安全间距，保证两者永不重叠。
internal val LivePillEndClearance = 76.dp
private val LivePillMinHeight = 48.dp
private val LivePillDotSize = 7.dp
private val LivePillBorderWidth = 0.5.dp
private const val LivePillEnterMs = 180
private const val LivePillExitMs = 120
private const val LivePillInitialScale = 0.95f
private const val LivePillPulseMinAlpha = 0.35f
private const val LivePillPulseMs = 900
private const val LivePillBorderAlpha = 0.55f

// 与 SlashCommandPopup 保持单一判定真源，决定悬浮执行胶囊是否让位。
internal fun isSlashPopupVisible(draft: String, commands: List<SlashCommand>): Boolean {
    val query = parseSlashDraftQuery(draft) ?: return false
    return filterSlashCommands(commands, query).isNotEmpty()
}

// 隔离 preparedPagesFlow 收集的薄壳：确保流式阶段绝不牵连 ChatScaffoldContent / 顶栏 / 输入栏重组。
@Composable
internal fun LiveExecutionPillHost(
    generating: Boolean,
    sessionId: String?,
    preparedPagesFlow: StateFlow<Map<String, PreparedChatContent>>,
    suppressed: Boolean,
    hazeState: HazeState?,
    onOpenSheet: (String) -> Unit,
    modifier: Modifier = Modifier,
    retryLabel: String? = null,
    statusLabel: String? = null,
) {
    var lastSessionId by remember { mutableStateOf(sessionId) }
    var adoptedSessionId by remember { mutableStateOf<String?>(null) }
    if (sessionId != lastSessionId) {
        adoptedSessionId = if (lastSessionId == null && sessionId != null) sessionId else null
        lastSessionId = sessionId
    }
    val preparedPages by preparedPagesFlow.collectAsStateWithLifecycle()
    val target = if (!generating || suppressed) {
        null
    } else {
        val isAdopted = sessionId != null && sessionId == adoptedSessionId
        val page = preparedPages[sessionId.orEmpty()] ?: preparedPages[""].takeIf { isAdopted }
        page?.let {
            resolveLiveProcessTarget(
                generating = true,
                messages = it.messages,
                preparedMessages = it.bodies,
                newerCount = it.newerCount,
            )
        }
    }
    LiveExecutionPill(
        target = target,
        hazeState = hazeState,
        onOpenSheet = onOpenSheet,
        modifier = modifier,
        retryLabel = retryLabel,
        statusLabel = statusLabel,
        immediateExit = suppressed,
    )
}

// 悬浮实时执行胶囊（Muse / Gemini 纯净流式模式）：
// 仅在助手进入思考/工具且尚无正文时悬浮于输入栏上方，不推高 bottomBar、不遮挡 FollowFab、
// 在任务展开面板或斜杠面板在场时主动即时让位（零残影遮挡），同时承接网络重试与触顶压缩提示避免静默吞错。
@Composable
internal fun LiveExecutionPill(
    target: LiveProcessTarget?,
    hazeState: HazeState?,
    onOpenSheet: (String) -> Unit,
    modifier: Modifier = Modifier,
    retryLabel: String? = null,
    statusLabel: String? = null,
    immediateExit: Boolean = false,
) {
    var lastTarget by remember { mutableStateOf(target) }
    if (target != null) lastTarget = target
    val shown = target ?: lastTarget
    val visible = target != null

    AnimatedVisibility(
        visible = visible,
        enter = scaleIn(
            animationSpec = tween(durationMillis = LivePillEnterMs, easing = MioEaseOut),
            initialScale = LivePillInitialScale,
        ) + fadeIn(animationSpec = tween(durationMillis = LivePillEnterMs, easing = MioEaseOut)),
        exit = if (immediateExit) {
            ExitTransition.None
        } else {
            scaleOut(
                animationSpec = tween(durationMillis = LivePillExitMs, easing = MioEaseOut),
                targetScale = LivePillInitialScale,
            ) + fadeOut(animationSpec = tween(durationMillis = LivePillExitMs, easing = MioEaseOut))
        },
        modifier = modifier.padding(
            start = Dimens.pageSideInset,
            end = LivePillEndClearance,
            bottom = Dimens.spacingS,
        ),
    ) {
        if (shown == null) return@AnimatedVisibility
        LiveExecutionPillCard(
            target = shown,
            hazeState = hazeState,
            retryLabel = retryLabel,
            statusLabel = statusLabel,
            onClick = { onOpenSheet(shown.messageId) },
        )
    }
}

@Composable
private fun LiveExecutionPillCard(
    target: LiveProcessTarget,
    hazeState: HazeState?,
    retryLabel: String?,
    statusLabel: String?,
    onClick: () -> Unit,
) {
    val reducedMotion = LocalReducedMotion.current
    val interactionSource = remember { MutableInteractionSource() }
    val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, hazeState)
    val label = retryLabel ?: statusLabel ?: processTimelineLabel(target.timeline)
    val isError = retryLabel != null
    val icon = processTimelineIcon(target.timeline)
    val actionDesc = stringResource(R.string.chat_process_trigger_desc)

    val dotAlpha = if (!reducedMotion) {
        val transition = rememberInfiniteTransition(label = "livePillPulse")
        val animated by transition.animateFloat(
            initialValue = LivePillPulseMinAlpha,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = LivePillPulseMs, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "livePillPulseAlpha",
        )
        animated
    } else {
        1f
    }

    val accentColor = if (isError) MaterialTheme.textColors.danger else MaterialTheme.colorScheme.primary
    val labelColor = if (isError) MaterialTheme.textColors.danger else MaterialTheme.textColors.primary
    // 单源材质收口（DESIGN.md §6）：Modifier.surface 已完成圆角裁切与描边，仅在材质无描边时补极轻兜底发丝边，杜绝双裁切双描边。
    val fallbackBorder = if (surfaceStyle.stroke == null) {
        Modifier.border(
            width = LivePillBorderWidth,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = LivePillBorderAlpha),
            shape = CircleShape,
        )
    } else {
        Modifier
    }

    Box(
        modifier = Modifier
            .pressScale(interactionSource)
            .surface(surfaceStyle, CircleShape, hazeState)
            .then(fallbackBorder),
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = LivePillMinHeight)
                .minimumInteractiveComponentSize()
                .testTag(LiveExecutionPillTag)
                .semantics { contentDescription = "$actionDesc：$label" }
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = onClick,
                )
                .padding(horizontal = Dimens.spacingL, vertical = Dimens.spacingS),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            Box(
                modifier = Modifier
                    .size(LivePillDotSize)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = dotAlpha)),
            )
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(ChatPartsDimens.stepIconSize),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = labelColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(
                imageVector = AppIcons.Chevron_Right,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(ChatPartsDimens.stepIconSize),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun LiveExecutionPillPreview() {
    MioTheme {
        LiveExecutionPill(
            target = LiveProcessTarget(
                messageId = "a1",
                timeline = extractAssistantProcessTimeline(
                    listOf(
                        ChatMessagePart.Thinking("正在分析代码结构……"),
                        ChatMessagePart.Tool("read_file", "", running = true),
                    ),
                ),
            ),
            hazeState = null,
            onOpenSheet = {},
        )
    }
}
