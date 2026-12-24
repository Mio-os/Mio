package com.mine.mio.feature.chat.message

import com.mine.mio.core.contentui.render.CodeLongPressOwnership
import com.mine.mio.core.contentui.render.LocalCodeLongPressEnabled
import com.mine.mio.core.contentui.render.LocalCodeLongPressOwnership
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.pipeline.withInlineSearchCitations
import com.mine.mio.core.audio.TtsPlaybackPhase
import kotlin.math.roundToInt

@Composable
internal fun MessageBubbleContent(
    message: ChatMessage,
    displayedParts: List<ChatMessagePart>,
    enabled: Boolean,
    readOnly: Boolean,
    config: MessageDisplayConfig,
    ttsPhase: TtsPlaybackPhase?,
    onCopy: (() -> Unit)?,
    onRetry: () -> Unit,
    onListen: (() -> Unit)?,
    onExpandEdit: ((String, String) -> Unit)?,
    onEdit: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    allowEdit: Boolean = true,
    sessionBusy: Boolean = false,
    isGreeting: Boolean = false,
    rowKey: String = message.id,
    content: @Composable () -> Unit,
) {
    val state = LocalMessageInteraction.current
    if (state == null || readOnly) {
        if (readOnly) MessageTextSelection(content) else content()
        return
    }

    val owner by remember(state, rowKey) {
        derivedStateOf { (state.active as? MessageInteraction.Menu)?.takeIf { it.rowKey == rowKey } }
    }
    val selecting by remember(state, message.id, enabled) {
        derivedStateOf {
            (state.active as? MessageInteraction.Selecting)?.takeIf { enabled && it.message.id == message.id }
        }
    }
    val menu = owner
    if (menu != null) {
        DisposableEffect(state, menu) { onDispose { state.close(menu) } }
        if (!enabled) SideEffect { state.close(menu) }
    }

    var showEdit by remember(rowKey) { mutableStateOf(false) }
    val codeLongPressOwnership = remember { CodeLongPressOwnership() }
    CompositionLocalProvider(
        LocalCodeLongPressEnabled provides (selecting == null),
        LocalCodeLongPressOwnership provides codeLongPressOwnership,
    ) {
        val longPress = if (enabled && selecting == null) {
            messageLongPress(codeLongPressOwnership) { anchor, point -> state.open(rowKey, anchor, point) }
        } else Modifier
        val start = selecting?.takeIf { it.menu.rowKey == rowKey }?.start
        val placement = if (start != null) Modifier.onPlaced { start.placed = true } else Modifier
        Box(longPress.then(placement)) {
            InlineSelectionBody(selecting, rowKey, content)
            if (menu != null && enabled) {
                val mutableMessage = message.parts.none { it is ChatMessagePart.Summary }
                val canMutate = mutableMessage && !sessionBusy
                val selectionParts = remember(displayedParts, config.markdownEnabled, message.role) {
                    val display = if (config.markdownEnabled && message.role == ChatRole.Assistant) {
                        displayedParts.withInlineSearchCitations()
                    } else displayedParts
                    messageBodyTextParts(display)
                }
                MessageContextMenu(
                    anchor = menu.anchor,
                    hazeState = config.hazeState,
                    ttsPhase = ttsPhase.takeIf { mutableMessage },
                    onDismiss = { state.close(menu) },
                    onCopy = onCopy,
                    onRetry = onRetry.takeIf { canMutate && !isGreeting },
                    onListen = onListen,
                    onSelect = if (selectionParts.isNotEmpty()) ({
                        state.select(menu, message, MessageSelectionBody(selectionParts, config.markdownEnabled, config.latexEnabled))
                    }) else null,
                    onEdit = if (canMutate && allowEdit) ({
                        if (onExpandEdit != null) onExpandEdit(message.id, message.parts.copyableText()) else showEdit = true
                    }) else null,
                    onDelete = if (canMutate) ({ onDelete(message.id) }) else null,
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

internal fun messageBodyTextParts(parts: List<ChatMessagePart>): List<String> = parts.mapNotNull { part ->
    when (part) {
        is ChatMessagePart.Text -> part.content.takeUnless(String::isBlank)
        is ChatMessagePart.Summary -> part.content.takeUnless(String::isBlank)
        else -> null
    }
}

private class PressCoordinates { var current: LayoutCoordinates? = null }

@Composable
private fun messageLongPress(
    codeLongPressOwnership: CodeLongPressOwnership,
    onLongPress: (IntOffset, Offset) -> Unit,
): Modifier {
    val currentAction by rememberUpdatedState(onLongPress)
    val coordinates = remember { PressCoordinates() }
    val actionLabel = stringResource(R.string.chat_message_options)
    return Modifier
        .onPlaced { coordinates.current = it }
        .pointerInput(codeLongPressOwnership) {
            awaitEachGesture {
                val down = awaitFirstDown()
                if (codeLongPressOwnership.isClaimed(down.id)) return@awaitEachGesture
                val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                if (held.isConsumed || codeLongPressOwnership.isClaimed(down.id)) return@awaitEachGesture
                held.consume()
                val at = held.position
                val windowPoint = coordinates.current?.takeIf { it.isAttached }?.localToWindow(at) ?: Offset.Unspecified
                currentAction(IntOffset(at.x.roundToInt(), at.y.roundToInt()), windowPoint)
                waitForUpOrCancellation()?.consume()
            }
        }
        .semantics {
            onLongClick(label = actionLabel) { currentAction(IntOffset.Zero, Offset.Unspecified); true }
        }
}
