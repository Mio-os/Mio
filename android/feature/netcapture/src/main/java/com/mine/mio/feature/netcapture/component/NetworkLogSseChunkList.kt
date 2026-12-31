package com.mine.mio.feature.netcapture.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.codeHighlightColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.netcapture.NetcaptureDimens
import com.mine.mio.feature.netcapture.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val StreamRowPadH = 12.dp
private val StreamHeaderTopGap = 6.dp
private val StreamArrowGap = 4.dp
private val StreamActionPadH = 6.dp
private val StreamActionPadV = 2.dp

// 格式化 JSON 事件流卡片：完整保留浏览器 SSE Event 语义（event / id / retry / comment / data），
// 默认全展开、可按事件或 JSON 节点折叠、完全虚拟化、单行不折行、共享横向滚动。
@Composable
internal fun SseEventStreamCard(
    chunks: List<SseChunk>,
    modifier: Modifier = Modifier,
) {
    var collapsedEvents by remember { mutableStateOf(emptySet<Int>()) }
    var collapsedNodes by remember { mutableStateOf(emptySet<SseNodeKey>()) }
    var rows by remember { mutableStateOf<List<SseStreamRow>>(emptyList()) }
    var openedText by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(chunks, collapsedEvents, collapsedNodes) {
        rows = withContext(Dispatchers.Default) {
            buildSseStreamRows(chunks, collapsedEvents, collapsedNodes)
        }
    }

    val hScroll = rememberHorizontalCodeScrollState("sse_stream")
    val hasCollapsed = collapsedEvents.isNotEmpty() || collapsedNodes.isNotEmpty()
    val badge = stringResource(R.string.netcapture_sse_stream_badge, chunks.size)

    VirtualCodeBlockCard(
        badge = badge,
        hScroll = hScroll,
        modifier = modifier,
        headerActions = {
            Text(
                text = stringResource(
                    if (hasCollapsed) R.string.netcapture_expand_all else R.string.netcapture_collapse_all,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.textColors.link,
                modifier = Modifier
                    .clickable {
                        if (hasCollapsed) {
                            collapsedEvents = emptySet()
                            collapsedNodes = emptySet()
                        } else {
                            collapsedEvents = chunks.mapTo(HashSet(chunks.size)) { it.index }
                            collapsedNodes = emptySet()
                        }
                    }
                    .padding(horizontal = StreamActionPadH, vertical = StreamActionPadV),
            )
        },
    ) {
        items(
            items = rows,
            key = { it.stableKey },
            contentType = { it::class.simpleName },
        ) { item ->
            when (item) {
                is SseStreamRow.EventHeader -> SseEventHeaderRow(
                    item = item,
                    hScroll = hScroll,
                    onToggle = {
                        collapsedEvents = if (item.eventIndex in collapsedEvents) {
                            collapsedEvents - item.eventIndex
                        } else {
                            collapsedEvents + item.eventIndex
                        }
                    },
                )
                is SseStreamRow.MetaField -> SseMetaFieldRow(item = item, hScroll = hScroll)
                is SseStreamRow.JsonDataLine -> JsonTreeRow(
                    row = item.row,
                    expanded = item.expanded,
                    hScroll = hScroll,
                    extraDepth = item.extraDepth,
                    onToggle = {
                        val nodeKey = SseNodeKey(item.eventIndex, item.rowIndex)
                        collapsedNodes = if (nodeKey in collapsedNodes) {
                            collapsedNodes - nodeKey
                        } else {
                            collapsedNodes + nodeKey
                        }
                    },
                    onOpen = { showLabel ->
                        openedText = if (showLabel) item.row.label.orEmpty() else item.row.value
                    },
                )
                is SseStreamRow.RawDataLine -> SseRawDataLineRow(
                    line = item.text,
                    hScroll = hScroll,
                    onOpen = { openedText = item.text },
                )
            }
        }
    }

    openedText?.let { full ->
        FullTextBottomSheet(text = full, onDismiss = { openedText = null })
    }
}

@Composable
private fun SseEventHeaderRow(
    item: SseStreamRow.EventHeader,
    hScroll: HorizontalCodeScrollState,
    onToggle: () -> Unit,
) {
    val colors = MaterialTheme.codeHighlightColors
    val muted = MaterialTheme.textColors.secondary
    val label = remember(item, colors, muted) {
        buildAnnotatedString {
            withStyle(SpanStyle(color = colors.function)) { append("#${item.eventIndex}") }
            item.chunk.event?.let { ev ->
                withStyle(SpanStyle(color = muted)) { append(" · ") }
                withStyle(SpanStyle(color = colors.keyword)) { append("event: ") }
                withStyle(SpanStyle(color = colors.string)) { append(escapeSingleLine(ev)) }
            }
            item.chunk.id?.let { id ->
                withStyle(SpanStyle(color = muted)) { append(" · ") }
                withStyle(SpanStyle(color = colors.keyword)) { append("id: ") }
                withStyle(SpanStyle(color = colors.number)) { append(escapeSingleLine(id)) }
            }
            if (item.collapsed) {
                withStyle(SpanStyle(color = muted)) { append("  … (${item.chunk.rawChars})") }
            }
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .virtualHorizontalSlide(hScroll)
            .padding(
                start = StreamRowPadH,
                end = StreamRowPadH,
                top = if (item.eventIndex > 1) StreamHeaderTopGap else NetcaptureDimens.jsonNodeVerticalPadding,
                bottom = NetcaptureDimens.jsonNodeVerticalPadding,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = LocalMioIconPack.current.resolve(MioIconKey.ChevronRight),
            contentDescription = null,
            tint = muted,
            modifier = Modifier
                .size(NetcaptureDimens.jsonArrowSize)
                .rotate(if (item.collapsed) 0f else 90f),
        )
        Spacer(Modifier.width(StreamArrowGap))
        Text(text = label, style = VirtualCodeTextStyle, softWrap = false, maxLines = 1)
    }
}

@Composable
private fun SseMetaFieldRow(item: SseStreamRow.MetaField, hScroll: HorizontalCodeScrollState) {
    val colors = MaterialTheme.codeHighlightColors
    val text = remember(item, colors) {
        buildAnnotatedString {
            if (item.isComment) {
                withStyle(SpanStyle(color = colors.comment)) {
                    append(": ")
                    append(escapeSingleLine(item.value))
                }
            } else {
                withStyle(SpanStyle(color = colors.keyword)) { append(item.name) }
                withStyle(SpanStyle(color = colors.punctuation)) { append(": ") }
                withStyle(SpanStyle(color = colors.string)) { append(escapeSingleLine(item.value)) }
            }
        }
    }
    val indent = NetcaptureDimens.jsonDepthIndent + NetcaptureDimens.jsonArrowSize + StreamArrowGap
    Text(
        text = text,
        style = VirtualCodeTextStyle,
        softWrap = false,
        maxLines = 1,
        modifier = Modifier
            .fillMaxWidth()
            .virtualHorizontalSlide(hScroll)
            .padding(
                start = StreamRowPadH + indent,
                end = StreamRowPadH,
                top = NetcaptureDimens.jsonNodeVerticalPadding,
                bottom = NetcaptureDimens.jsonNodeVerticalPadding,
            ),
    )
}

@Composable
private fun SseRawDataLineRow(
    line: String,
    hScroll: HorizontalCodeScrollState,
    onOpen: () -> Unit,
) {
    val colors = MaterialTheme.codeHighlightColors
    val text = remember(line, colors) {
        buildAnnotatedString {
            withStyle(SpanStyle(color = colors.string)) { append(escapeSingleLine(line)) }
        }
    }
    val indent = NetcaptureDimens.jsonDepthIndent + NetcaptureDimens.jsonArrowSize + StreamArrowGap
    val clickable = if (line.length > SingleLineRenderMaxChars) Modifier.clickable(onClick = onOpen) else Modifier
    Text(
        text = text,
        style = VirtualCodeTextStyle,
        softWrap = false,
        maxLines = 1,
        modifier = Modifier
            .fillMaxWidth()
            .then(clickable)
            .virtualHorizontalSlide(hScroll)
            .padding(
                start = StreamRowPadH + indent,
                end = StreamRowPadH,
                top = NetcaptureDimens.jsonNodeVerticalPadding,
                bottom = NetcaptureDimens.jsonNodeVerticalPadding,
            ),
    )
}
