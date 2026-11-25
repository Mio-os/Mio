package com.mine.mio.feature.chat.message.parts.richtext

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.scrollableArea
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.chat.message.CanonicalSelectionDocument
import com.mine.mio.feature.chat.message.LocalDocumentReadAnchor
import com.mine.mio.feature.chat.message.LocalDocumentReadRowKey
import com.mine.mio.feature.chat.message.LocalDocumentReadVisibility
import com.mine.mio.feature.chat.message.LocalDocumentReadViewport
import com.mine.mio.feature.chat.message.LocalListAnchor
import com.mine.mio.feature.chat.message.TailScrollOffset
import com.mine.mio.feature.chat.message.NativeListRelocation
import com.mine.mio.feature.chat.message.document.DocumentBlock
import com.mine.mio.feature.chat.message.document.SourceSpan
import com.mine.mio.feature.chat.message.presentation.*
import com.mine.mio.feature.chat.message.rememberChildReadingScroll
import com.mine.mio.feature.chat.message.streamContentSize

internal val DocumentReasoningMaxHeight = 320.dp
private val DocumentReasoningPreviewHeight = 100.dp

/** A thought is a literal source document, compiled and paced by the page. Its existing fold
 * remains the outer row; only the readable interior virtualizes the same bounded text slices. */
@Composable
internal fun DocumentReasoningContent(source: CanonicalSelectionDocument, preview: Boolean = false, state: LazyListState? = null) {
    val key = LocalDocumentReadRowKey.current ?: return
    val document = source.document
    val rows = remember(document, key) {
        val block = document.blocks.singleOrNull() ?: return@remember emptyList()
        boundedTimelineRows(ChatRow(key, RowContentType.THINKING, document.stamp.revision, block.s1Span,
            GroupDecoration(key.messageId, SurfaceRole.NONE, 0, true, true),
            RowPayload.DocumentBlockPayload(block, emptyList(), document.s1Source, document)))
    }
    val anchor = LocalDocumentReadAnchor.current
    val target = anchor?.takeIf { it.textPosition && it.messageId == document.id.messageId && it.partKey == document.id.partKey }
    val targetRow = target?.let { read -> rows.indexOfFirst { it.s1Span.contains(read.s1Span.start) }.takeIf { it >= 0 } }
    val list = state ?: rememberLazyListState(initialFirstVisibleItemIndex = targetRow ?: 0)
    RestoreInnerSourcePosition(list, targetRow, target)
    val permission = LocalListAnchor.current
    var restoredSource by remember(list) { mutableStateOf<String?>(null) }
    SideEffect { if (target != null) restoredSource = document.s1Source }
    LaunchedEffect(list, document.s1Source, permission, target) {
        snapshotFlow {
            list.layoutInfo
            target == null && permission?.canFollow() == true && restoredSource != document.s1Source &&
                !list.isScrollInProgress && list.canScrollForward
        }.collect { allowed ->
            if (allowed) list.scrollToItem(rows.lastIndex.coerceAtLeast(0), TailScrollOffset)
        }
    }
    var viewport by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val clip = remember { { viewport } }
    val input = rememberChildReadingScroll(list)
    val style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.textColors.secondary)
    CompositionLocalProvider(LocalDocumentReadViewport provides clip) {
        ProvideTextStyle(style) {
            LazyColumn(state = list, userScrollEnabled = false, overscrollEffect = null,
                modifier = Modifier.fillMaxWidth().streamContentSize(document.s1Source)
                    .heightIn(max = if (preview) DocumentReasoningPreviewHeight else DocumentReasoningMaxHeight)
                    .onPlaced { viewport = it }
                    .scrollableArea(input, Orientation.Vertical, bringIntoViewSpec = NativeListRelocation)) {
                itemsIndexed(rows, key = { _, row -> row.key.toString() }) { index, row ->
                    val visible = remember(list, index) { { list.layoutInfo.visibleItemsInfo.any { it.index == index } } }
                    val paragraph = (row.payload as RowPayload.DocumentBlockPayload).block as DocumentBlock.Paragraph
                    CompositionLocalProvider(LocalDocumentReadVisibility provides visible) { DocumentInlineText(paragraph.inlines) }
                }
            }
        }
    }
}
