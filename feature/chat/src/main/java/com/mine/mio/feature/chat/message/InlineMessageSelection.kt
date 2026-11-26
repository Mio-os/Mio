package com.mine.mio.feature.chat.message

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
import androidx.compose.runtime.compositionLocalOf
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
import com.mine.mio.core.model.ChatMessage
import kotlinx.coroutines.flow.first

private const val StartTextId = "mio.selection.startText"
private val LocalSelectionStart = compositionLocalOf<InlineSelectionStart?> { null }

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

internal class InlineSelectionText(private val id: String, val text: AnnotatedString, private val firstPlacement: () -> Unit = {}) {
    private var coordinates: LayoutCoordinates? = null
    private var layout: TextLayoutResult? = null
    private var wasPlaced = false
    val modifier = Modifier.onGloballyPositioned {
        coordinates = it
        if (!wasPlaced) { wasPlaced = true; firstPlacement() }
    }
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
internal fun inlineSelectionText(text: AnnotatedString, sourceSpan: com.mine.mio.feature.chat.message.document.SourceSpan? = null,
    canonicalMapped: Boolean = false): InlineSelectionText? {
    val start = LocalSelectionStart.current
    val owner = LocalCanonicalSelectionOwner.current
    val span = sourceSpan ?: LocalCanonicalSelectionSpan.current
    val canonical = remember(text, owner, span, canonicalMapped) {
        if (canonicalMapped) text else canonicalSelectionAnnotations(text, owner, span)
    }
    if (start == null && canonical === text && !canonicalMapped) return null
    val id = remember(start) { start?.newId().orEmpty() }
    val node = remember(start, id, canonical) {
        val annotated = AnnotatedString.Builder(canonical).apply {
            if (start != null) addStringAnnotation(StartTextId, id, 0, text.length)
        }
        InlineSelectionText(id, annotated.toAnnotatedString()) { owner?.textRegistrationChanged() }
    }
    DisposableEffect(start, node) {
        start?.add(node)
        onDispose { start?.remove(node); owner?.textRegistrationChanged() }
    }
    return node
}

@Composable
internal fun inlineSelectionText(text: String, sourceSpan: com.mine.mio.feature.chat.message.document.SourceSpan? = null): InlineSelectionText? {
    return inlineSelectionText(remember(text) { AnnotatedString(text) }, sourceSpan)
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
        CompositionLocalProvider(LocalSelectionStart provides start, LocalCanonicalSelectionOwner provides owner) { body() }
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
            snapshotFlow {
                listState.layoutInfo.visibleItemsInfo.any { item ->
                    val key = item.key.toString()
                    key == owner.rowKey || owner.rowKey.startsWith("$key:")
                }
            }.first { !it }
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
internal fun KeepInlineSelectionOnCurrentMessage(
    state: MessageInteractionState,
    messages: List<ChatMessage>,
    bodies: Map<String, MessageSelectionBody>? = null,
) {
    val current by rememberUpdatedState(messages)
    val currentBodies by rememberUpdatedState(bodies)
    LaunchedEffect(state) {
        snapshotFlow {
            val owner = state.active as? MessageInteraction.Selecting
            owner?.takeIf { active ->
                val message = current.firstOrNull { it.id == active.message.id }
                message == null || (currentBodies?.let { it[active.message.id] != active.body }
                    ?: (message.parts != active.message.parts))
            }
        }.collect { stale -> stale?.let(state::close) }
    }
}
