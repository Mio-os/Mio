package com.mine.minechat.feature.netcapture.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.model.NetworkLogEntry
import com.mine.minechat.feature.netcapture.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ── 响应体页签私有尺寸 ──
private val ResponseSideInset = 16.dp
private val ResponseTopInset = 8.dp
private val ResponseBottomInset = 8.dp
private val ResponseSummarySpacing = 2.dp
private val ResponseSwitchVertical = 4.dp

/** 原文视图最多一次铺多少字符（超长只铺头部并提示导出，拒「50 万字符进一个 Text」）。 */
private const val ResponseRawDisplayMaxChars = 200_000

private enum class ResponseView { Chunks, Raw }

/**
 * 响应体页签：摘要（类型 / 体积 / 块数 / 接收中）+ 导出 + 「分块 / 原文」两视图。
 *
 * 分块 = [splitSseChunks] 把 SSE 原文按空行分帧，逐条列出**流式里的每一个 chunk**（列表在
 * NetworkLogSseChunkList.kt）；非 SSE 正文没有分块可给，只显示原文。解析在 `Dispatchers.Default`
 * 上做，换内容不闪空（[rememberSseChunks] 保留上一份结果直到新结果就绪）。
 */
@Composable
internal fun ResponseContent(entry: NetworkLogEntry, snackbarState: AppSnackbarState) {
    val body = entry.responseBody
    if (body == null) {
        SheetEmptyHint(hint = responseEmptyHint(entry))
        return
    }
    val chunks = rememberSseChunks(body).value
    var view by rememberSaveable(entry.id) { mutableStateOf(ResponseView.Chunks) }
    Column(modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
        ResponseSummary(entry = entry, chunkCount = chunks.size, snackbarState = snackbarState)
        if (chunks.isNotEmpty()) {
            ResponseViewSwitch(current = view, onSelect = { view = it })
        }
        when {
            body.isEmpty() && entry.responseBodyDone ->
                SheetEmptyHint(hint = stringResource(R.string.netcapture_empty_response))
            view == ResponseView.Chunks && chunks.isNotEmpty() -> SseChunkList(chunks)
            else -> ResponseRawText(entry = entry, body = body)
        }
    }
}

/** 未采集时的原因文案：进行中 / 非文本 / 开关未开（或服务端没吐正文）。 */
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

/**
 * 摘要行：`Content-Type · 体积 · N 块 · 接收中`（+ 右侧导出响应体）。
 * 体积是**实际到达字节数**（截断后继续计数），所以截断条目也能看出真实大小。
 */
@Composable
private fun ResponseSummary(entry: NetworkLogEntry, chunkCount: Int, snackbarState: AppSnackbarState) {
    val type = responseContentType(entry)?.substringBefore(';')?.trim()
    val chunkLabel = stringResource(R.string.netcapture_response_chunk_count, chunkCount)
    val liveLabel = stringResource(R.string.netcapture_response_live)
    val meta = buildList {
        type?.takeIf { it.isNotEmpty() }?.let { add(it) }
        add(formatByteSize(entry.responseBodyBytes))
        if (chunkCount > 0) add(chunkLabel)
        if (!entry.responseBodyDone) add(liveLabel)
    }.joinToString(" · ")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = ResponseSideInset, end = ResponseBottomInset, top = ResponseTopInset),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(ResponseSummarySpacing),
        ) {
            Text(
                text = meta,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (entry.responseBodyTruncated) {
                Text(
                    text = stringResource(
                        R.string.netcapture_response_truncated,
                        NetworkLogEntry.RESPONSE_BODY_MAX_CHARS / 10_000,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        NetworkLogResponseExportButton(entry = entry, snackbarState = snackbarState)
    }
}

/** 「分块 / 原文」切换：只在真有 SSE 分块时出现（普通 JSON 响应不提供分块）。 */
@Composable
private fun ResponseViewSwitch(current: ResponseView, onSelect: (ResponseView) -> Unit) {
    Row(
        modifier = Modifier.padding(horizontal = ResponseSideInset, vertical = ResponseSwitchVertical),
        horizontalArrangement = Arrangement.spacedBy(ResponseSwitchVertical),
    ) {
        FilterChip(
            selected = current == ResponseView.Chunks,
            onClick = { onSelect(ResponseView.Chunks) },
            label = { Text(stringResource(R.string.netcapture_response_view_chunks)) },
        )
        FilterChip(
            selected = current == ResponseView.Raw,
            onClick = { onSelect(ResponseView.Raw) },
            label = { Text(stringResource(R.string.netcapture_response_view_raw)) },
        )
    }
}

/** 原文视图：等宽 + 可选中；超长只铺头部并提示导出。 */
@Composable
private fun ResponseRawText(entry: NetworkLogEntry, body: String) {
    val shown = body.take(ResponseRawDisplayMaxChars)
    SelectionContainer {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = ResponseSideInset,
                    end = ResponseSideInset,
                    top = ResponseTopInset,
                    bottom = ResponseBottomInset,
                ),
        ) {
            Text(text = shown, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            if (shown.length < body.length) {
                Text(
                    text = stringResource(
                        R.string.netcapture_body_raw_capped,
                        ResponseRawDisplayMaxChars / 10_000,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = ResponseSwitchVertical),
                )
            }
            if (!entry.responseBodyDone) {
                Text(
                    text = stringResource(R.string.netcapture_response_live_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = ResponseSwitchVertical),
                )
            }
        }
    }
}

/**
 * 分块解析：后台线程 + **保留上一份结果**（换 body 时先给旧列表，新结果就绪再顶替），
 * 流式接收期间每秒几次增量刷新也不会闪成空列表。
 */
@Composable
private fun rememberSseChunks(body: String): State<List<SseChunk>> {
    val state = remember { mutableStateOf(emptyList<SseChunk>()) }
    LaunchedEffect(body) {
        val parsed = withContext(Dispatchers.Default) { splitSseChunks(body) }
        state.value = parsed
    }
    return state
}