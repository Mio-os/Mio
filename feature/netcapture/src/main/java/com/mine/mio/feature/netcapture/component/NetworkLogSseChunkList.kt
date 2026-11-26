package com.mine.mio.feature.netcapture.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.netcapture.R

// ── 分块列表 / 整块弹层私有尺寸 ──
private val ChunkSideInset = 16.dp
private val ChunkVertical = 6.dp
private val ChunkLineSpacing = 2.dp

// 单块（chunk）行内最多显示几行载荷；完整内容点击进弹层
private const val ChunkInlineMaxLines = 8

// 弹层里全文分段铺的块大小
private const val ChunkFullTextChars = 8_000

// SSE 分块列表：每行 = 序号 + 事件名/字符数 + 载荷预览；点行进弹层看整块原文（LazyColumn 承载）
@Composable
internal fun SseChunkList(chunks: List<SseChunk>) {
    var opened by remember { mutableStateOf<SseChunk?>(null) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        // 悬浮页签条避让：滚到底时最后一块不被药丸压住
        contentPadding = PaddingValues(bottom = Dimens.segmentTabClearance),
    ) {
        items(chunks, key = { it.index }) { chunk ->
            SseChunkRow(chunk = chunk, onClick = { opened = chunk })
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = ChunkSideInset),
                color = MaterialTheme.colorScheme.outlineVariant,
            )
        }
    }
    opened?.let { chunk ->
        ChunkFullTextSheet(chunk = chunk, onDismiss = { opened = null })
    }
}

// 单块行：载荷按 ChunkInlineMaxLines 行截断（完整内容点开）
@Composable
private fun SseChunkRow(chunk: SseChunk, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = ChunkSideInset, vertical = ChunkVertical),
        verticalArrangement = Arrangement.spacedBy(ChunkLineSpacing),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = stringResource(R.string.netcapture_chunk_index, chunk.index),
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.textColors.link,
            )
            Text(
                text = chunkMeta(chunk),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.textColors.secondary,
            )
        }
        if (chunk.data.isNotEmpty()) {
            Text(
                text = chunk.data,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                maxLines = ChunkInlineMaxLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// 行尾元信息：`event: message · 128 字符`（无事件名时只有字符数）
@Composable
private fun chunkMeta(chunk: SseChunk): String {
    val size = stringResource(R.string.netcapture_chunk_size, chunk.rawChars)
    return chunk.event?.let { event -> stringResource(R.string.netcapture_chunk_event, event, size) } ?: size
}

// 整块全文弹层（分段铺，防单块超长时整串进一个 Text）
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChunkFullTextSheet(chunk: SseChunk, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
    ) {
        val segmentCount = if (chunk.data.isEmpty()) 0 else (chunk.data.length + ChunkFullTextChars - 1) / ChunkFullTextChars
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(ChunkSideInset),
        ) {
            item(key = "header") {
                Column {
                    Text(
                        text = stringResource(R.string.netcapture_chunk_index, chunk.index),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.textColors.link,
                    )
                    Text(
                        text = chunkMeta(chunk),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.textColors.secondary,
                    )
                }
            }
            items(segmentCount, key = { it }) { segmentIndex ->
                val start = segmentIndex * ChunkFullTextChars
                val end = minOf(chunk.data.length, start + ChunkFullTextChars)
                Text(
                    text = chunk.data.substring(start, end),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(top = ChunkLineSpacing),
                )
            }
        }
    }
}