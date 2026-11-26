package com.mine.mio.feature.chat.message

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mine.mio.core.audio.TtsPlaybackPhase
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.FlowExecution
import com.mine.mio.core.model.MessageSource
import com.mine.mio.feature.chat.message.parts.DeliverableBar
import com.mine.mio.feature.chat.message.parts.FlowProcessRow
import com.mine.mio.feature.chat.message.parts.FoldHeader
import com.mine.mio.feature.chat.message.parts.segmentActivityOf
import com.mine.mio.feature.chat.message.presentation.reportRowResourceReady

private val FlatHeaderGap = 8.dp
private val FlatChromeGap = 2.dp
private val FlatLoadingIndicatorSize = 16.dp
private const val FlatChromeEnterMs = 220
private const val FlatChromeExitMs = 300

internal data class FlatMessageActions(
    val onRegenerate: (String) -> Unit,
    val onSwipeVersion: (String, Int) -> Unit,
    val onDelete: (String) -> Unit,
    val onEdit: (String, String) -> Unit,
    val onExpandEdit: ((String, String) -> Unit)? = null,
)

@Composable
internal fun FlatMessageChrome(
    tag: String, message: ChatMessage, displayedParts: List<ChatMessagePart>, config: MessageDisplayConfig,
    streaming: Boolean, versions: List<String>?, actions: FlatMessageActions, onCopy: () -> Unit,
    onRetry: () -> Unit, ttsPhase: TtsPlaybackPhase?, onListen: (() -> Unit)?, modifier: Modifier,
    surging: Boolean, readOnly: Boolean, flowRun: FlowExecution?, processSteps: List<ChatMessagePart>,
    processExpanded: Boolean, onProcessToggle: () -> Unit,
) {
    val isUser = message.role == ChatRole.User
    val trigger = isUser && message.source != MessageSource.USER
    DisableSelection {
        Column(modifier.fillMaxWidth(), horizontalAlignment = if (isUser) Alignment.End else Alignment.Start) {
            when {
                tag == "loading" -> {
                    reportRowResourceReady(tag, ready = false)
                    CircularProgressIndicator(Modifier.size(FlatLoadingIndicatorSize), strokeWidth = 2.dp)
                }
                tag.startsWith("process:") -> FoldHeader(segmentActivityOf(processSteps), processExpanded, onProcessToggle)
                tag == "flow" -> flowRun?.let { FlowProcessRow(it) }
                tag == "trigger" || tag == "header" && trigger -> {
                    EventTriggerCard(message, config)
                    flowRun?.let { FlowProcessRow(it) }
                }
                tag == "header" -> if (!isUser || config.userAvatar) {
                    MessageHeader(isUser, config, message.createdAt, surging, message.modelId)
                    Spacer(Modifier.height(FlatHeaderGap))
                }
                tag == "footer" && !trigger -> FlatMessageFooter(message, displayedParts, config, streaming,
                    versions, actions, onCopy, onRetry, ttsPhase, onListen, readOnly)
            }
        }
    }
}

@Composable
private fun FlatMessageFooter(
    message: ChatMessage, displayedParts: List<ChatMessagePart>, config: MessageDisplayConfig,
    streaming: Boolean, versions: List<String>?, actions: FlatMessageActions, onCopy: () -> Unit,
    onRetry: () -> Unit, ttsPhase: TtsPlaybackPhase?, onListen: (() -> Unit)?, readOnly: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(FlatChromeGap),
        horizontalAlignment = if (message.role == ChatRole.User) Alignment.End else Alignment.Start) {
        val deliverables = remember(displayedParts) { displayedParts.filterIsInstance<ChatMessagePart.Deliverable>() }
        if (deliverables.isNotEmpty()) DeliverableBar(deliverables)
        AnimatedVisibility(visible = !streaming && !readOnly,
            enter = expandVertically(tween(FlatChromeEnterMs), expandFrom = Alignment.Top) + fadeIn(tween(FlatChromeEnterMs)),
            exit = shrinkVertically(tween(FlatChromeExitMs)) + fadeOut(tween(FlatChromeExitMs))) {
            MessageActions(message.id, message, versions, onCopy, onRetry, actions.onSwipeVersion, ttsPhase, onListen)
        }
        if (config.tokenStats) {
            val hasStats = message.usage != null || message.stats != null
            val state = remember(message.id) { MutableTransitionState(hasStats && !streaming) }
            state.targetState = hasStats
            AnimatedVisibility(visibleState = state,
                enter = expandVertically(tween(FlatChromeEnterMs), expandFrom = Alignment.Top) + fadeIn(tween(FlatChromeEnterMs)),
                exit = shrinkVertically(tween(FlatChromeExitMs)) + fadeOut(tween(FlatChromeExitMs))) {
                MessageStatsLine(message)
            }
        }
    }
}
