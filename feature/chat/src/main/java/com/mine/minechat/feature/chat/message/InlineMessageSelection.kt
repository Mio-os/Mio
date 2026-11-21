package com.mine.minechat.feature.chat.message

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import com.mine.minechat.core.model.ChatMessage
import kotlinx.coroutines.flow.first

private const val StartTextId = "minechat.selection.startText"
private val LocalSelectionStart = staticCompositionLocalOf<InlineSelectionStart?> { null }

internal class InlineSelectionStart(private val point: Offset) {
    var placed by mutableStateOf(false)
    private var nextId = 0
    private val targets = mutableListOf<InlineSelectionText>()

    fun newId(): String = (nextId++).toString()
    fun add(node: InlineSelectionText) { targets += node }
    fun remove(node: InlineSelectionText) { targets -= node }

    fun findRange(texts: List<AnnotatedString>): TextRange? {
        val hits = targets.mapNotNull { it.hit(point) }.sortedBy { it.distance }
        var offset = 0
        val ranges = mutableMapOf<String, Int>()
        for (text in texts) {
            text.getStringAnnotations(StartTextId, 0, text.length).firstOrNull()?.let { ranges[it.item] = offset }
            offset += text.length
        }
        for (hit in hits) {
            val start = ranges[hit.id] ?: continue
            return TextRange(start + hit.range.start, start + hit.range.end)
        }
        return null
    }
}

internal data class InlineSelectionHit(val id: String, val range: TextRange, val distance: Float)

internal class InlineSelectionText(private val id: String, val text: AnnotatedString) {
    private var coordinates: LayoutCoordinates? = null
    private var layout: TextLayoutResult? = null
    val modifier = Modifier.onGloballyPositioned { coordinates = it }
    val onTextLayout: (TextLayoutResult) -> Unit = { layout = it }

    fun hit(point: Offset): InlineSelectionHit? {
        val coords = coordinates?.takeIf { it.isAttached } ?: return null
        val layout = layout ?: return null
        val bounds = coords.boundsInWindow()
        if (bounds.isEmpty || text.isEmpty()) return null
        val clamped = if (point == Offset.Unspecified) bounds.topLeft else bounds.closestPoint(point)
        val local = coords.windowToLocal(clamped)
        val range = layout.getWordBoundary(layout.getOffsetForPosition(local).coerceAtMost(text.length - 1))
        if (range.collapsed) return null
        return InlineSelectionHit(id, range, if (point == Offset.Unspecified) bounds.top else (clamped - point).getDistanceSquared())
    }
}

private fun Rect.closestPoint(point: Offset) = Offset(point.x.coerceIn(left, right), point.y.coerceIn(top, bottom))

@Composable
internal fun inlineSelectionText(text: AnnotatedString): InlineSelectionText? {
    val start = LocalSelectionStart.current ?: return null
    val id = remember(start) { start.newId() }
    val node = remember(start, id, text) {
        val annotated = AnnotatedString.Builder(text).apply { addStringAnnotation(StartTextId, id, 0, text.length) }
        InlineSelectionText(id, annotated.toAnnotatedString())
    }
    DisposableEffect(start, node) {
        start.add(node)
        onDispose { start.remove(node) }
    }
    return node
}

@Composable
internal fun inlineSelectionText(text: String): InlineSelectionText? {
    if (LocalSelectionStart.current == null) return null
    return inlineSelectionText(remember(text) { AnnotatedString(text) })
}

@Composable
internal fun InlineSelectionBody(owner: MessageInteraction.Selecting?, rowKey: String, content: @Composable () -> Unit) {
    // The same body survives registrar changes, including its folds and inner scroll states.
    val currentContent by rememberUpdatedState(content)
    val body = remember { movableContentOf { currentContent() } }
    if (owner == null) {
        DisableSelection { body() }
    } else {
        val start = owner.start.takeIf { owner.menu.rowKey == rowKey }
        CompositionLocalProvider(LocalSelectionStart provides start) { body() }
    }
}

@Composable
internal fun InlineNonBodyContent(content: @Composable () -> Unit) {
    if (LocalMessageInteraction.current == null) content() else DisableSelection(content)
}

@Composable
internal fun InlineSelectionLifecycle(state: MessageInteractionState, listState: LazyListState) {
    when (val owner = state.active) {
        is MessageInteraction.Menu -> LaunchedEffect(listState, owner) {
            snapshotFlow { listState.layoutInfo.visibleItemsInfo.any { it.key == owner.rowKey } }.first { !it }
            state.close(owner)
        }
        is MessageInteraction.Selecting -> {
            if (LocalOnBackPressedDispatcherOwner.current != null) BackHandler { state.close(owner) }
            LaunchedEffect(owner) {
                snapshotFlow { owner.start.placed }.first { it }
                // Let all Text nodes finish their global-position callbacks for this placement.
                withFrameNanos { }
                val selection = state.selection
                selection.startAt(owner.start)
                snapshotFlow { selection.selectedTexts }.first {
                    owner.observeSelection(it)
                    it.isEmpty()
                }
                state.close(owner)
            }
        }
        null -> Unit
    }
}

private fun SelectionState.startAt(start: InlineSelectionStart) {
    val range = start.findRange(getSelectableTexts())
    if (range != null) select(range) else extendSelectionByWord()
}

@Composable
internal fun KeepInlineSelectionOnCurrentMessage(state: MessageInteractionState, messages: List<ChatMessage>) {
    val current by rememberUpdatedState(messages)
    LaunchedEffect(state) {
        snapshotFlow {
            val owner = state.active as? MessageInteraction.Selecting
            owner?.takeIf { active -> current.none { it.id == active.message.id && it.parts == active.message.parts } }
        }.collect { stale -> stale?.let(state::close) }
    }
}
