package com.mine.mio.feature.netcapture.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.NetworkLogEntry
import com.mine.mio.feature.netcapture.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.mine.mio.core.designsystem.component.MioChip
import com.mine.mio.core.designsystem.theme.mioBaselines

// ── 响应体页签私有尺寸 ──
private val ResponseSideInset = 16.dp
private val ResponseTopInset = 8.dp
private val ResponseSummarySpacing = 2.dp
private val ResponseSwitchSpacing = 8.dp
private val ResponseSwitchVertical = 4.dp

private enum class ResponseView { Raw, Formatted }

private data class ParsedResponseBody(
    val lines: TextLineIndex = TextLineIndex.build(""),
    val sseChunks: List<SseChunk> = emptyList(),
    val jsonDocument: RequestBodyDocument? = null,
)

// 响应体页签：摘要 + 「原文 / 事件流(或格式化 JSON)」切换；优先展示原文，两种模式均完全虚拟化、单行不折行、横向滚动。
@Composable
internal fun ResponseContent(entry: NetworkLogEntry) {
    val body = entry.responseBody
    if (body == null) {
        SheetEmptyHint(hint = responseEmptyHint(entry))
        return
    }
    if (body.isEmpty() && entry.responseBodyDone) {
        SheetEmptyHint(hint = stringResource(R.string.netcapture_empty_response))
        return
    }
    val parsed by rememberParsedResponse(body)
    val hasSse = parsed.sseChunks.isNotEmpty()
    val hasJson = !hasSse && parsed.jsonDocument != null
    var view by rememberSaveable(entry.id) { mutableStateOf(ResponseView.Raw) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = LocalSettingsTabsTopInset.current),
    ) {
        ResponseSummary(entry = entry, eventCount = parsed.sseChunks.size)
        if (hasSse || hasJson) {
            ResponseViewSwitch(
                current = view,
                formattedLabel = stringResource(
                    if (hasSse) R.string.netcapture_response_view_events else R.string.netcapture_response_view_json,
                ),
                onSelect = { view = it },
            )
        }
        val cardModifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .padding(
                start = ResponseSideInset,
                end = ResponseSideInset,
                top = ResponseSwitchVertical,
                bottom = MaterialTheme.mioBaselines.segmentTabClearance,
            )
        when {
            view == ResponseView.Formatted && hasSse -> SseEventStreamCard(
                chunks = parsed.sseChunks,
                modifier = cardModifier,
            )
            view == ResponseView.Formatted && hasJson -> ResponseJsonCard(
                document = parsed.jsonDocument!!,
                modifier = cardModifier,
            )
            else -> RawTextBodyCard(
                lines = parsed.lines,
                badge = if (hasSse) "SSE RAW" else if (hasJson) "RAW" else "TEXT",
                modifier = cardModifier,
            )
        }
    }
}

@Composable
private fun ResponseJsonCard(document: RequestBodyDocument, modifier: Modifier = Modifier) {
    var collapsed by remember(document) { mutableStateOf(emptySet<Int>()) }
    var visible by remember(document) { mutableStateOf(document.visibleRows()) }
    LaunchedEffect(document, collapsed) {
        visible = withContext(Dispatchers.Default) { document.visibleRows(collapsed) }
    }
    JsonBodyCard(
        document = document,
        visible = visible,
        hasCollapsed = collapsed.isNotEmpty(),
        onToggle = { index ->
            collapsed = if (index in collapsed) collapsed - index else collapsed + index
        },
        onToggleAll = {
            collapsed = if (collapsed.isEmpty()) document.allContainerIndices() else emptySet()
        },
        modifier = modifier,
    )
}

// 未采集时的原因文案：进行中 / 非文本 / 开关未开
@Composable
private fun responseEmptyHint(entry: NetworkLogEntry): String {
    val type = responseContentType(entry)
    return when {
        entry.responseCode == null && entry.error == null -> stringResource(R.string.netcapture_pending)
        entry.responseCode == null -> stringResource(R.string.netcapture_empty_response)
        looksBinaryType(type) -> stringResource(R.string.netcapture_response_binary, type.orEmpty())
        else -> stringResource(R.string.netcapture_response_not_captured)
    }
}

// 摘要行：`Content-Type · 体积 · N 事件 · 接收中`（+ 截断提示）
@Composable
private fun ResponseSummary(entry: NetworkLogEntry, eventCount: Int) {
    val type = responseContentType(entry)?.substringBefore(';')?.trim()
    val eventLabel = stringResource(R.string.netcapture_response_chunk_count, eventCount)
    val liveLabel = stringResource(R.string.netcapture_response_live)
    val meta = buildList {
        type?.takeIf { it.isNotEmpty() }?.let { add(it) }
        add(formatByteSize(entry.responseBodyBytes))
        if (eventCount > 0) add(eventLabel)
        if (!entry.responseBodyDone) add(liveLabel)
    }.joinToString(" · ")
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = ResponseSideInset, end = ResponseSideInset, top = ResponseTopInset),
        verticalArrangement = Arrangement.spacedBy(ResponseSummarySpacing),
    ) {
        Text(
            text = meta,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = MaterialTheme.mioCodeFontFamily,
            color = MaterialTheme.textColors.secondary,
        )
        if (entry.responseBodyTruncated) {
            Text(
                text = stringResource(
                    R.string.netcapture_response_truncated,
                    NetworkLogEntry.RESPONSE_BODY_MAX_CHARS / 10_000,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.textColors.danger,
            )
        }
    }
}

// 「原文 / 事件流(或格式化 JSON)」切换条
@Composable
private fun ResponseViewSwitch(
    current: ResponseView,
    formattedLabel: String,
    onSelect: (ResponseView) -> Unit,
) {
    Row(
        modifier = Modifier.padding(horizontal = ResponseSideInset, vertical = ResponseSwitchVertical),
        horizontalArrangement = Arrangement.spacedBy(ResponseSwitchSpacing),
    ) {
        MioChip(
            selected = current == ResponseView.Raw,
            onClick = { onSelect(ResponseView.Raw) },
            label = { Text(stringResource(R.string.netcapture_response_view_raw)) },
        )
        MioChip(
            selected = current == ResponseView.Formatted,
            onClick = { onSelect(ResponseView.Formatted) },
            label = { Text(formattedLabel) },
        )
    }
}

// 后台解析响应体：行索引 + SSE 事件流（或纯 JSON 文档），换 body 时保留上一帧避免闪烁。
@Composable
private fun rememberParsedResponse(body: String): State<ParsedResponseBody> {
    val state = remember { mutableStateOf(ParsedResponseBody(lines = TextLineIndex.build(body))) }
    LaunchedEffect(body) {
        val parsed = withContext(Dispatchers.Default) {
            val lines = TextLineIndex.build(body)
            val sse = splitSseChunks(body)
            val json = if (sse.isEmpty()) parseJsonDocumentOrNull(body) else null
            ParsedResponseBody(lines = lines, sseChunks = sse, jsonDocument = json)
        }
        state.value = parsed
    }
    return state
}
