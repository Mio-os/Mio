package com.mine.mio.feature.netcapture.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.CenteredScrollableBox
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.netcapture.R
import com.mine.mio.feature.netcapture.RequestBodySession
import com.mine.mio.feature.netcapture.RequestBodyState
import com.mine.mio.core.designsystem.component.MioCircularProgressIndicator
import com.mine.mio.core.designsystem.component.MioModalBottomSheet
import com.mine.mio.core.designsystem.theme.mioBaselines

private val BodyCardTopGap = 8.dp
private val BodyActionPadH = 6.dp
private val BodyActionPadV = 2.dp

@Composable
internal fun RequestBodyTabContent(session: RequestBodySession, bytes: Long?, selected: Boolean) {
    if (bytes == null || bytes == 0L) {
        SheetEmptyHint(stringResource(R.string.netcapture_empty_body))
        return
    }
    // 离场副本维持原画面；后台读取恰好结束时，不让屏外页参与新的布局。
    var lastShown by remember(session) { mutableStateOf<RequestBodyState>(RequestBodyState.Idle) }
    val shown = if (selected) {
        val latest by session.state.collectAsStateWithLifecycle()
        SideEffect { lastShown = latest }
        latest
    } else lastShown
    val cardModifier = Modifier
        .fillMaxSize()
        .padding(
            start = MaterialTheme.mioBaselines.pageSideInset,
            end = MaterialTheme.mioBaselines.pageSideInset,
            top = LocalSettingsTabsTopInset.current + BodyCardTopGap,
            bottom = MaterialTheme.mioBaselines.segmentTabClearance,
        )
    when (shown) {
        is RequestBodyState.Tree -> JsonBodyCard(
            document = shown.document,
            visible = shown.visible,
            hasCollapsed = shown.collapsed.isNotEmpty(),
            onToggle = session::toggle,
            onToggleAll = { session.setAllCollapsed(shown.collapsed.isEmpty()) },
            modifier = cardModifier,
        )
        is RequestBodyState.Raw -> RawTextBodyCard(
            lines = shown.lines,
            badge = "RAW",
            modifier = cardModifier,
        )
        RequestBodyState.Unavailable -> SheetEmptyHint(stringResource(R.string.netcapture_body_unavailable))
        else -> CenteredScrollableBox(Modifier.fillMaxSize()) {
            if (com.mine.mio.core.designsystem.component.rememberDelayedLoading(selected)) {
                MioCircularProgressIndicator()
            }
        }
    }
}

// 虚拟化 JSON 代码块卡片（请求体与纯 JSON 响应体共用）：默认全展开、单行不折行、横向滚动、可折叠。
@Composable
internal fun JsonBodyCard(
    document: RequestBodyDocument,
    visible: IntArray,
    hasCollapsed: Boolean,
    onToggle: (Int) -> Unit,
    onToggleAll: () -> Unit,
    modifier: Modifier = Modifier,
    badge: String = "JSON",
) {
    val hScroll = rememberHorizontalCodeScrollState(document)
    var opened by rememberSaveable { mutableStateOf<Int?>(null) }
    var showLabel by rememberSaveable { mutableStateOf(false) }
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
                    .clickable(onClick = onToggleAll)
                    .padding(horizontal = BodyActionPadH, vertical = BodyActionPadV),
            )
        },
    ) {
        items(
            count = visible.size,
            key = { visible[it] },
            contentType = { document.rows[visible[it]].kind },
        ) { position ->
            val index = visible[position]
            val row = document.rows[index]
            JsonTreeRow(
                row = row,
                expanded = visible.getOrNull(position + 1) == index + 1,
                hScroll = hScroll,
                onToggle = { onToggle(index) },
                onOpen = { label -> showLabel = label; opened = index },
            )
        }
    }
    opened?.let { document.rows.getOrNull(it) }?.let { row ->
        FullTextBottomSheet(
            text = if (showLabel) row.label.orEmpty() else row.value,
            onDismiss = { opened = null },
        )
    }
}

// 虚拟化原文代码块卡片（非 JSON 请求体与响应原文共用）：按自然行 O(1) 虚拟化、单行不换行、横向滚动、行级高亮。
@Composable
internal fun RawTextBodyCard(
    lines: TextLineIndex,
    badge: String,
    modifier: Modifier = Modifier,
) {
    val hScroll = rememberHorizontalCodeScrollState(badge)
    var openedLine by remember { mutableStateOf<String?>(null) }
    VirtualCodeBlockCard(
        badge = badge,
        hScroll = hScroll,
        modifier = modifier,
    ) {
        items(
            count = lines.lineCount,
            key = { it },
            contentType = { "raw_line" },
        ) { lineIndex ->
            val line = lines.lineAt(lineIndex)
            val click = if (line.length > SingleLineRenderMaxChars) {
                Modifier.clickable { openedLine = line }
            } else {
                Modifier
            }
            HighlightedRawLine(line = line, hScroll = hScroll, modifier = click)
        }
    }
    openedLine?.let { full ->
        FullTextBottomSheet(text = full, onDismiss = { openedLine = null })
    }
}

// 超长字段/单行全文弹层：虚拟化分段渲染，供长文本完整阅读与选词复制。
@Composable
internal fun FullTextBottomSheet(text: String, onDismiss: () -> Unit) {
    val lines = remember(text) { TextLineIndex.build(text) }
    MioModalBottomSheet(onDismissRequest = onDismiss) {
        SelectionContainer {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(
                    start = MaterialTheme.mioBaselines.pageSideInset,
                    end = MaterialTheme.mioBaselines.pageSideInset,
                    bottom = MaterialTheme.mioBaselines.segmentTabClearance,
                ),
            ) {
                items(count = lines.lineCount, key = { it }) { index ->
                    val line = lines.lineAt(index)
                    if (line.length <= SingleLineRenderMaxChars) {
                        Text(text = line, style = VirtualCodeTextStyle)
                    } else {
                        for (c in 0 until chunkCount(line)) {
                            Text(text = textChunk(line, c), style = VirtualCodeTextStyle)
                        }
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun JsonBodyCardPreview() {
    val document = remember { """{"model":"gemini-2.5-pro","messages":[{"role":"user","content":"你好"}]}""".byteInputStream().use(::readJsonDocument) }
    MioTheme {
        JsonBodyCard(
            document = document,
            visible = document.visibleRows(),
            hasCollapsed = false,
            onToggle = {},
            onToggleAll = {},
            modifier = Modifier.fillMaxSize().padding(MaterialTheme.mioBaselines.pageSideInset),
        )
    }
}
