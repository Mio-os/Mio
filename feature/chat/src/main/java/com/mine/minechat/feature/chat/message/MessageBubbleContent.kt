package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.voice.TtsPlaybackPhase
import dev.chrisbanes.haze.HazeState
import kotlin.math.roundToInt

@Composable
internal fun MessageBubbleContent(
    message: ChatMessage,
    displayedParts: List<ChatMessagePart>,
    enabled: Boolean,
    readOnly: Boolean,
    hazeState: HazeState?,
    ttsPhase: TtsPlaybackPhase?,
    onCopy: () -> Unit,
    onRetry: () -> Unit,
    onListen: (() -> Unit)?,
    onExpandEdit: ((String, String) -> Unit)?,
    onEdit: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    content: @Composable () -> Unit,
) {
    val state = LocalMessageInteraction.current
    if (state == null || readOnly) {
        if (readOnly) MessageTextSelection(content) else content()
        return
    }

    val slice = LocalReadBodySlice.current
    val rowKey = slice?.key(message.id) ?: message.id
    val owner by remember(state, rowKey) { derivedStateOf { state.active?.takeIf { it.rowKey == rowKey } } }
    val active = owner.takeIf { enabled }
    val capturedOwner = owner
    if (capturedOwner != null) {
        DisposableEffect(state, capturedOwner) { onDispose { state.close(capturedOwner) } }
        if (!enabled) SideEffect { state.close(capturedOwner) }
    }

    var showEdit by remember(rowKey) { mutableStateOf(false) }
    CompositionLocalProvider(LocalMessageHandlesCodeLongPress provides enabled) {
        val longPress = if (enabled && active !is MessageInteraction.Selecting) {
            messageLongPress { state.open(rowKey, it) }
        } else Modifier
        Box(longPress) {
            ExplicitMessageSelection(active as? MessageInteraction.Selecting, state::close, content)
            if (active is MessageInteraction.Menu) {
                val mutableMessage = message.parts.none { it is ChatMessagePart.Summary }
                MessageContextMenu(
                    anchor = active.anchor,
                    hazeState = hazeState,
                    ttsPhase = ttsPhase.takeIf { mutableMessage },
                    onDismiss = { state.close(active) },
                    onCopy = onCopy,
                    onRetry = onRetry.takeIf { mutableMessage },
                    onListen = onListen,
                    onSelect = if (hasSelectableText(displayedParts, slice)) ({ state.select(active) }) else null,
                    onEdit = if (mutableMessage) ({
                        if (onExpandEdit != null) onExpandEdit(message.id, message.parts.copyableText()) else showEdit = true
                    }) else null,
                    onDelete = if (mutableMessage) ({ onDelete(message.id) }) else null,
                )
            }
        }
    }
    if (showEdit) {
        MessageEditDialog(
            initial = message.parts.copyableText(),
            onConfirm = { showEdit = false; onEdit(message.id, it) },
            onDismiss = { showEdit = false },
        )
    }
}

private fun hasSelectableText(parts: List<ChatMessagePart>, slice: ReadBodySlice?): Boolean =
    if (slice == null) parts.any(::hasRenderedText) else hasRenderedText(parts.getOrNull(slice.part))

private fun hasRenderedText(part: ChatMessagePart?): Boolean = when (part) {
    is ChatMessagePart.Text -> part.content.isNotBlank()
    is ChatMessagePart.Summary -> part.content.isNotBlank()
    is ChatMessagePart.Thinking -> part.content.isNotBlank()
    else -> false
}

@Composable
private fun messageLongPress(onLongPress: (IntOffset) -> Unit): Modifier {
    val currentAction by rememberUpdatedState(onLongPress)
    val actionLabel = stringResource(R.string.chat_message_options)
    return Modifier
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                held.consume()
                currentAction(IntOffset(held.position.x.roundToInt(), held.position.y.roundToInt()))
                waitForUpOrCancellation()?.consume()
            }
        }
        .semantics {
            onLongClick(label = actionLabel) { currentAction(IntOffset.Zero); true }
        }
}
