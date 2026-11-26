package com.mine.mio.feature.chat.message.run

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.audio.TtsPlaybackPhase
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.message.MessageActions
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.MessageHeader
import com.mine.mio.feature.chat.message.MessageStatsLine
import com.mine.mio.feature.chat.message.parts.ChatPartsDimens
import com.mine.mio.feature.chat.message.parts.DeliverableBar

private val RunFoldButtonPadding = 6.dp
private val RunFoldIconSize = 18.dp
private val RunFooterGap = 2.dp
private const val RunFooterEnterMs = 220
private const val RunFooterExitMs = 300
private const val RunPulseAlphaMin = 0.4f
private const val RunPulseMs = 900

internal data class RunMessageActions(
    val onRegenerate: (String) -> Unit,
    val onSwipeVersion: (String, Int) -> Unit,
    val onDelete: (String) -> Unit,
    val onEdit: (String, String) -> Unit,
    val onExpandEdit: ((String, String) -> Unit)? = null,
)

@Composable
internal fun RunBubbleHeader(
    run: ConversationItem.AgentRun,
    config: MessageDisplayConfig,
    collapsed: Boolean,
    surging: Boolean,
    onToggleCollapse: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val anchor = run.primaryAssistant ?: run.triggerMessage
    val stateDesc = stringResource(if (collapsed) R.string.chat_rich_details_collapsed else R.string.chat_rich_details_expanded)
    val actionDesc = stringResource(if (collapsed) R.string.chat_run_expand else R.string.chat_run_collapse)
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MessageHeader(
            isUser = false,
            config = config,
            createdAt = anchor?.createdAt ?: 0L,
            surging = surging,
            modelId = run.primaryAssistant?.modelId,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = AppIcons.Chevron_Right,
            contentDescription = actionDesc,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .clip(CircleShape)
                .semantics { stateDescription = stateDesc }
                .clickable(role = Role.Button, onClick = onToggleCollapse)
                .padding(RunFoldButtonPadding)
                .size(RunFoldIconSize)
                .rotate(if (collapsed) 90f else -90f),
        )
    }
}

@Composable
internal fun RunCollapsedStrip(
    summary: RunSummary,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val statusText = when {
        summary.runningToolName != null -> stringResource(R.string.chat_run_collapsed_tooling, summary.runningToolName)
        summary.isThinking -> stringResource(R.string.chat_run_collapsed_thinking)
        summary.isRunning -> stringResource(R.string.chat_run_collapsed_running)
        summary.isInterrupted -> stringResource(R.string.chat_run_collapsed_interrupted)
        summary.toolCount > 0 -> stringResource(R.string.chat_run_collapsed_done_tools, summary.toolCount)
        else -> stringResource(R.string.chat_run_collapsed_done)
    }
    val pulse = if (summary.isRunning) {
        val transition = rememberInfiniteTransition(label = "runCollapsedPulse")
        transition.animateFloat(
            initialValue = RunPulseAlphaMin,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(RunPulseMs, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "runCollapsedAlpha",
        )
    } else null

    val icon = if (summary.runningToolName != null || summary.toolCount > 0) AppIcons.Settings_Mcp else AppIcons.Model_Thinking
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(role = Role.Button, onClick = onExpand)
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (summary.isRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .size(ChatPartsDimens.stepIconSize)
                .graphicsLayer { alpha = pulse?.value ?: 1f },
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelMedium,
                color = if (summary.isRunning) MaterialTheme.colorScheme.primary else MaterialTheme.textColors.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (summary.previewLine.isNotBlank()) {
                Text(
                    text = summary.previewLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.textColors.tertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun RunBubbleFooter(
    run: ConversationItem.AgentRun,
    config: MessageDisplayConfig,
    streaming: Boolean,
    readOnly: Boolean,
    actions: RunMessageActions,
    ttsPhase: TtsPlaybackPhase?,
    onCopy: () -> Unit,
    onRetry: () -> Unit,
    onListen: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val primary = run.primaryAssistant ?: return
    val deliverables = remember(run.segments) {
        run.segments.filterIsInstance<RunSegment.AssistantSegment>()
            .flatMap { it.message.parts.filterIsInstance<ChatMessagePart.Deliverable>() }
    }
    Column(
        modifier = modifier.padding(top = RunFooterGap),
        verticalArrangement = Arrangement.spacedBy(RunFooterGap),
        horizontalAlignment = Alignment.Start,
    ) {
        if (deliverables.isNotEmpty()) DeliverableBar(deliverables)
        AnimatedVisibility(
            visible = !streaming && !readOnly,
            enter = expandVertically(tween(RunFooterEnterMs), expandFrom = Alignment.Top) + fadeIn(tween(RunFooterEnterMs)),
            exit = shrinkVertically(tween(RunFooterExitMs)) + fadeOut(tween(RunFooterExitMs)),
        ) {
            MessageActions(
                messageId = primary.id,
                message = primary,
                versions = run.versions,
                onCopy = onCopy,
                onRegenerate = onRetry,
                onSwipeVersion = actions.onSwipeVersion,
                ttsPhase = ttsPhase,
                onListen = onListen,
            )
        }
        if (config.tokenStats) {
            val hasStats = primary.usage != null || primary.stats != null
            val visibleState = remember(primary.id) { MutableTransitionState(hasStats && !streaming) }
            visibleState.targetState = hasStats
            AnimatedVisibility(
                visibleState = visibleState,
                enter = expandVertically(tween(RunFooterEnterMs), expandFrom = Alignment.Top) + fadeIn(tween(RunFooterEnterMs)),
                exit = shrinkVertically(tween(RunFooterExitMs)) + fadeOut(tween(RunFooterExitMs)),
            ) {
                MessageStatsLine(primary)
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun RunBubbleHeaderFooterPreview() {
    MioTheme {
        val msg = ChatMessage("a1", ChatRole.Assistant, listOf(ChatMessagePart.Text("整理完成，共修复 3 处问题。")))
        val run = projectConversationItems(listOf(msg)).first() as ConversationItem.AgentRun
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RunBubbleHeader(run, MessageDisplayConfig(assistantName = "Mio"), collapsed = false, surging = false, onToggleCollapse = {})
            RunCollapsedStrip(RunSummary(31, 4.2f, 1, null, false, false, false, "整理完成，共修复 3 处问题。"), onExpand = {})
        }
    }
}
