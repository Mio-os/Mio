package com.mine.mio.feature.chat.message

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.mine.mio.feature.chat.message.document.ChatDocument
import com.mine.mio.feature.chat.message.document.EndpointAffinity
import com.mine.mio.feature.chat.message.document.SourceSpan
import com.mine.mio.feature.chat.message.presentation.ChatRow
import com.mine.mio.feature.chat.message.presentation.ReadAnchor
import com.mine.mio.feature.chat.message.presentation.RowKey
import kotlin.math.roundToInt

internal val LocalDocumentReadPositions = compositionLocalOf<DocumentReadPositions?> { null }
internal val LocalDocumentReadRowKey = compositionLocalOf<RowKey?> { null }
internal val LocalDocumentReadAnchor = compositionLocalOf<ReadAnchor?> { null }
internal val LocalDocumentReadViewport = compositionLocalOf<() -> LayoutCoordinates?> { { null } }
internal val LocalDocumentReadVisibility = compositionLocalOf<() -> Boolean> { { true } }

// Resolve source identity before the old visual slot: split/merge can legitimately replace that slot.
internal fun resolveReadRow(anchor: ReadAnchor, rows: List<ChatRow>): Int? {
    val candidates = rows.indices.filter { rows[it].key.messageId == anchor.messageId && rows[it].key.partKey == anchor.partKey }
    if (candidates.isEmpty()) return null
    if (anchor.s1Span.isEmpty && !anchor.textPosition) {
        candidates.firstOrNull { rows[it].key.blockSlotId == anchor.blockSlotId }?.let { return it }
    }
    val point = anchor.s1Span.start
    val real = candidates.filter { !rows[it].s1Span.isEmpty }
    val containing = real.firstOrNull {
        val span = rows[it].s1Span
        if (anchor.affinity == EndpointAffinity.TRAILING) point > span.start && point <= span.end else span.contains(point)
    }
    if (containing != null) return containing
    if (real.isEmpty()) return candidates.firstOrNull { rows[it].key.blockSlotId == anchor.blockSlotId } ?: candidates.first()
    return real.minByOrNull { index ->
        val span = rows[index].s1Span
        when { point < span.start -> span.start - point; point > span.end -> point - span.end; else -> 0 }
    }
}

private class ReadTextGeometry(val rowKey: RowKey, var document: ChatDocument, val s3Span: SourceSpan, val visible: () -> Boolean, val clip: () -> LayoutCoordinates?) {
    var desiredDocument = document
    var expectedText: AnnotatedString? = null
    var expectedStyle: TextStyle? = null
    var density: Density? = null
    var direction: LayoutDirection? = null
    var layout: TextLayoutResult? = null
    var coordinates: LayoutCoordinates? = null
    var top: Float? = null
}

internal class DocumentReadPositions {
    private data class Row(val payload: ChatRow, val coordinates: LayoutCoordinates, val top: Float, val height: Int)
    var viewport: LayoutCoordinates? = null
    var revision by mutableIntStateOf(0)
        private set
    private val placed = LinkedHashMap<RowKey, Row>()
    private val text = LinkedHashSet<ReadTextGeometry>()
    private val innerRestores = HashMap<RowKey, Any>()
    fun beginInnerRestore(key: RowKey, token: Any) {
        if (innerRestores[key] === token) return
        innerRestores[key] = token; revision++
    }
    fun endInnerRestore(key: RowKey, token: Any) {
        if (innerRestores[key] !== token) return
        innerRestores.remove(key); revision++
    }

    fun placeRow(row: ChatRow, coordinates: LayoutCoordinates) {
        val top = relativeTop(coordinates) ?: return
        val value = Row(row, coordinates, top, coordinates.size.height)
        if (placed[row.key] != value) { placed[row.key] = value; revision++ }
    }
    fun rowHeight(key: RowKey): Int? = placed[key]?.coordinates?.takeIf { it.isAttached }?.size?.height

    fun removeRow(key: RowKey) {
        val removed = placed.remove(key) != null
        val textsRemoved = text.removeAll { it.rowKey == key }
        if (removed || textsRemoved) revision++
    }
    private fun relativeTop(coordinates: LayoutCoordinates): Float? {
        val root = viewport?.takeIf { it.isAttached } ?: return null
        if (!coordinates.isAttached) return null
        return root.localPositionOf(coordinates, Offset.Zero).y
    }
    private fun liveText(row: ChatRow, minimum: ChatDocument? = null): List<ReadTextGeometry> {
        val document = minimum ?: (row.payload as? com.mine.mio.feature.chat.message.presentation.RowPayload.DocumentBlockPayload)?.document
        return text.filter {
            it.rowKey == row.key && it.visible() && it.coordinates?.isAttached == true && it.layout != null &&
                it.layout!!.layoutInput.text.length == it.s3Span.length && it.s3Span.length > 0 && validTextLayout(it) &&
                (document == null || it.document.id == document.id && it.document.options == document.options &&
                    if (minimum == null) it.document.stamp == document.stamp else
                        it.document.stamp.chainEpoch == document.stamp.chainEpoch && it.document.stamp.revision >= document.stamp.revision &&
                        it.document.s1Source.startsWith(document.s1Source) &&
                        (document.stamp.completionMode != com.mine.mio.feature.chat.message.document.CompletionMode.TERMINAL ||
                            it.document.stamp.completionMode == document.stamp.completionMode))
        }
    }

    private fun validTextLayout(geometry: ReadTextGeometry): Boolean {
        val result = geometry.layout ?: return false
        val coordinates = geometry.coordinates ?: return false
        if (result.size != coordinates.size) return false
        if (geometry.expectedText?.let { result.layoutInput.text != it } == true) return false
        if (geometry.expectedStyle?.let { !result.layoutInput.style.hasSameLayoutAffectingAttributes(it) } == true) return false
        if (geometry.density?.let { result.layoutInput.density.density != it.density || result.layoutInput.density.fontScale != it.fontScale } == true) return false
        return geometry.direction?.let { result.layoutInput.layoutDirection == it } != false
    }

    fun capture(rows: List<ChatRow>, list: LazyListState): SavedScroll? {
        val layout = list.layoutInfo
        val lineY = layout.beforeContentPadding.toFloat()
        val byLazyKey = rows.associateBy { it.key.toString() }
        val item = layout.visibleItemsInfo.firstOrNull { visible ->
            val actual = byLazyKey[visible.key]?.let { placed[it.key] }
            val top = actual?.coordinates?.let(::relativeTop) ?: (visible.offset + layout.beforeContentPadding).toFloat()
            visible.size > 0 && top + visible.size > lineY
        } ?: return null
        val index = rows.indexOfFirst { it.key.toString() == item.key }
        if (index < 0) return null
        val published = rows[index]
        val row = placed[published.key]?.payload ?: published
        if (row.key in innerRestores) return null
        val rowTop = placed[row.key]?.coordinates?.let(::relativeTop)
            ?: (item.offset + layout.beforeContentPadding).toFloat()
        val geometry = liveText(row).minByOrNull {
            val readY = maxOf(lineY, it.clip()?.let(::relativeTop) ?: lineY)
            val top = relativeTop(it.coordinates!!) ?: Float.MAX_VALUE
            val bottom = top + it.layout!!.size.height
            when { readY < top -> top - readY; readY >= bottom -> readY - bottom; else -> 0f }
        }
        val anchor = if (geometry != null) {
            val result = geometry.layout!!
            val top = relativeTop(geometry.coordinates!!)!!
            val readY = maxOf(lineY, geometry.clip()?.let(::relativeTop) ?: lineY)
            val line = result.getLineForVerticalPosition((readY - top).coerceIn(0f, (result.size.height - 1).coerceAtLeast(0).toFloat()))
            val offset = geometry.s3Span.start + result.getLineStart(line)
            // A displayed character disambiguates a paragraph boundary from the removed
            // separator immediately before it. An empty S3 point can map to that separator.
            val source = geometry.document.sourceMap.s3ToS1(SourceSpan(offset,
                (offset + 1).coerceAtMost(geometry.document.sourceMap.s2ToS3.toLength)))
            val sourcePoint = SourceSpan(source.span.start, source.span.start)
            val visibleTop = top + result.getLineTop(line)
            ReadAnchor(row.key.messageId, row.key.partKey, row.key.blockSlotId, sourcePoint,
                source.affinity, visibleTop.roundToInt(), (visibleTop - rowTop).roundToInt(), textPosition = true)
        } else ReadAnchor(row.key.messageId, row.key.partKey, row.key.blockSlotId, row.s1Span,
            viewportOffsetPx = rowTop.roundToInt())
        val byKey = rows.associateBy { it.key.toString() }
        val lastId = layout.visibleItemsInfo.lastOrNull()?.key?.let { byKey[it]?.key?.messageId }
        val previous = rows.take(index).lastOrNull { it.key.messageId != row.key.messageId }?.key?.messageId
        return SavedScroll(row.key.messageId, (-item.offset).coerceAtLeast(0), lastVisibleId = lastId,
            previousId = previous, readAnchor = anchor)
    }

    // Current pixel location of the same source character inside the current row. Null means
    // that text is not actually laid out yet; callers must wait for revision, not use old pixels.
    fun offsetFor(anchor: ReadAnchor, row: ChatRow, minimum: ChatDocument? = null): Int? {
        if (row.key in innerRestores) return null
        return sourceOffsetFor(anchor, row, minimum)
    }
    fun viewportOffsetFor(anchor: ReadAnchor, row: ChatRow, minimum: ChatDocument? = null): Int? {
        val inner = offsetFor(anchor, row, minimum) ?: return null
        val top = placed[row.key]?.coordinates?.let(::relativeTop) ?: return null
        return (top + inner).roundToInt()
    }
    fun rawOffsetFor(anchor: ReadAnchor, key: RowKey): Int? = placed[key]?.payload?.let { sourceOffsetFor(anchor, it) }

    private fun sourceOffsetFor(anchor: ReadAnchor, row: ChatRow, minimum: ChatDocument? = null): Int? {
        if (!anchor.textPosition) return anchor.innerScrollPx
        val point = anchor.s1Span.start
        val geometry = liveText(row, minimum).firstOrNull {
            val target = it.document.sourceMap.s1ToS3(SourceSpan(point, point), anchor.affinity).span.start
            target in it.s3Span.start..it.s3Span.end
        } ?: return null
        val result = geometry.layout!!
        val target = geometry.document.sourceMap.s1ToS3(SourceSpan(point, point), anchor.affinity).span.start
        val local = (target - geometry.s3Span.start).coerceIn(0, result.layoutInput.text.length)
        val line = result.getLineForOffset(local)
        val rowCoordinates = placed[row.key]?.coordinates ?: return null
        val rowTop = relativeTop(rowCoordinates) ?: return null
        val textTop = relativeTop(geometry.coordinates!!) ?: return null
        return (textTop - rowTop + result.getLineTop(line)).roundToInt()
    }

    private fun layoutText(geometry: ReadTextGeometry, result: TextLayoutResult) {
        if (geometry.layout === result && geometry.document == geometry.desiredDocument) return
        geometry.layout = result
        geometry.document = geometry.desiredDocument
        text += geometry; revision++
    }
    private fun placeText(geometry: ReadTextGeometry, coordinates: LayoutCoordinates) {
        val top = relativeTop(coordinates)
        val changed = geometry.coordinates !== coordinates || geometry.top != top
        geometry.coordinates = coordinates; geometry.top = top; text += geometry
        if (changed) revision++
    }
    private fun removeText(geometry: ReadTextGeometry) { if (text.remove(geometry)) revision++ }

    private fun bindText(geometry: ReadTextGeometry, source: CanonicalSelectionDocument,
        actualText: AnnotatedString?, style: TextStyle?, density: Density, direction: LayoutDirection) {
        geometry.desiredDocument = source.document
        geometry.expectedText = actualText; geometry.expectedStyle = style
        geometry.density = density; geometry.direction = direction
        val layout = geometry.layout ?: return
        val coordinates = geometry.coordinates?.takeIf { it.isAttached } ?: return
        // A global document revision is not a layout invalidation of its unchanged block.
        // Transfer only real cached layout evidence for identical input and layout metrics.
        if (actualText != null && style != null && layout.layoutInput.text == actualText &&
            layout.layoutInput.style.hasSameLayoutAffectingAttributes(style) &&
            layout.layoutInput.density.density == density.density && layout.layoutInput.density.fontScale == density.fontScale &&
            layout.layoutInput.layoutDirection == direction && layout.size == coordinates.size && geometry.document != source.document) {
            geometry.document = source.document; revision++
        }
    }

    internal fun hook(rowKey: RowKey, source: CanonicalSelectionDocument, local: SourceSpan, visible: () -> Boolean, clip: () -> LayoutCoordinates?): DocumentReadTextRegistration {
        val geometry = ReadTextGeometry(rowKey, source.document, local, visible, clip)
        return DocumentReadTextRegistration(
            DocumentReadTextHook(Modifier.onGloballyPositioned { placeText(geometry, it) }, { layoutText(geometry, it) }),
            { doc, input, style, density, direction -> bindText(geometry, doc, input, style, density, direction) },
            { removeText(geometry) },
        )
    }

}

internal data class DocumentReadTextHook(val modifier: Modifier, val onTextLayout: (TextLayoutResult) -> Unit)
internal data class DocumentReadTextRegistration(
    val hook: DocumentReadTextHook,
    val bind: (CanonicalSelectionDocument, AnnotatedString?, TextStyle?, Density, LayoutDirection) -> Unit,
    val dispose: () -> Unit,
)

@Composable
internal fun rememberDocumentReadText(
    source: CanonicalSelectionDocument?, span: SourceSpan?, actualText: AnnotatedString? = null, style: TextStyle? = null,
): DocumentReadTextHook? {
    val store = LocalDocumentReadPositions.current ?: return null
    val rowKey = LocalDocumentReadRowKey.current ?: return null
    if (source == null || span == null) return null
    val visible = LocalDocumentReadVisibility.current
    val clip = LocalDocumentReadViewport.current
    val local = SourceSpan((span.start - source.baseOffset).coerceAtLeast(0), (span.end - source.baseOffset).coerceAtLeast(0))
    val registration = remember(store, rowKey, local, visible, clip) { store.hook(rowKey, source, local, visible, clip) }
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    SideEffect { registration.bind(source, actualText, style, density, direction) }
    DisposableEffect(registration) { onDispose(registration.dispose) }
    return registration.hook
}
