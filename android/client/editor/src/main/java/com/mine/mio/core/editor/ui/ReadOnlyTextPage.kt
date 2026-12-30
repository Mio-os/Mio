package com.mine.mio.core.editor.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.MioDivider
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.style.pageCanvasSurface
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.editor.R
import com.mine.mio.core.editor.format.FileKind

// 只读浏览页（M1.5）：**不把文件读进内存**，随时间滚动窗口读盘，可看至 200MB。
//
// 与 AdvancedEditorPage 的分工：
//   · 可编辑档（≤ 本机可编辑上限）→ AdvancedEditorPage（分块可编辑）
//   · 超可编辑上限 → 本页（分页只读，绝不尝试编辑——改 200MB 文件既不安全也无意义）
//
// 渲染模型 = 固定窗口分页：LazyColumn 的 item 数 = ceil(lineCount / PAGE_LINES)，
// 每个 item 只在这一项进入可见区时才去读它的行。屏幕外不占内存，
// 所以"能滚多远"只受磁盘限制，不受堆限制。
private const val PAGE_LINES = ReadOnlyViewerUiState.PAGE_LINES

@Composable
fun ReadOnlyTextPage(
    state: ReadOnlyViewerUiState,
    onBack: () -> Unit,
    // (页号, 起始行, 结束行)；页号由本页按 PAGE_LINES 算出，调用方不必知道页大小
    onLoadPage: (page: Int, fromLine: Int, toLine: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsPage(
        title = state.title,
        onBack = onBack,
        // 只读浏览同样要顶栏恒定居顶（M3 pinned）
        collapsible = false,
        // 分页列表自滚
        contentScrollable = false,
    ) {
        Column(modifier = modifier.fillMaxSize()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when {
                    state.errorText != null -> EditorHint(state.errorText)
                    state.source == null -> EditorHint(stringResource(R.string.editor_loading))
                    else -> Pages(state = state, onLoadPage = onLoadPage)
                }
            }
            ReadOnlyStatusBar(state)
        }
    }
}

// 分页列表：每页一个 item，进可见区才读
@Composable
private fun Pages(
    state: ReadOnlyViewerUiState,
    onLoadPage: (Int, Int, Int) -> Unit,
) {
    val src = state.source ?: return
    val listState = rememberLazyListState()
    val pageCount = (src.lineCount + PAGE_LINES - 1) / PAGE_LINES
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(top = LocalSettingsTabsTopInset.current),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(count = pageCount, key = { it }) { page ->
            val from = page * PAGE_LINES
            val to = (from + PAGE_LINES).coerceAtMost(src.lineCount)
            PageBlock(
                page = page,
                lines = state.pageCache[page],
                monospace = state.kind.monospace,
                onFirstVisible = { onLoadPage(page, from, to) },
            )
        }
    }
}

// 单页：未加载时先占位（不高亮不重排），加载后显示
@Composable
private fun PageBlock(
    page: Int,
    lines: List<String>?,
    monospace: Boolean,
    onFirstVisible: () -> Unit,
) {
    LaunchedEffect(page) { onFirstVisible() }
    if (lines == null) {
        // 占位高度与加载后接近，避免滚动条跳动
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .surface(
                    pageCanvasSurface(LocalSurfaceEngine.current.pageCanvasColor()),
                    RectangleShape,
                )
                .padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingXs),
        ) {
            Text(
                text = "…",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.textColors.tertiary,
            )
        }
        return
    }
    Text(
        text = lines.joinToString("\n"),
        // 显式给样式与颜色：不写字色会落 Compose 默认黑（深色主题下不可读，编辑页踩过同一个坑）
        style = MaterialTheme.typography.bodySmall.copy(
            fontFamily = if (monospace) {
                MaterialTheme.mioCodeFontFamily
            } else {
                LocalMioStyleKit.current.tokens.typography.fontFamily
            },
            color = MaterialTheme.styleColors.colorScheme.onSurface,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.spacingM),
    )
}

// 底部状态栏：行数 · 编码 · 只读原因（必须让用户知道为什么不能改）
@Composable
private fun ReadOnlyStatusBar(state: ReadOnlyViewerUiState) {
    MioDivider(color = MaterialTheme.styleColors.colorScheme.outline.copy(alpha = 0.2f))
    androidx.compose.foundation.layout.Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingXs),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Dimens.spacingM),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "${state.lineCount} 行",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.textColors.tertiary,
        )
        Text(
            text = state.encodingName,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.textColors.tertiary,
        )
        state.readOnlyReason?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.textColors.tertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ReadOnlyTextPagePreview() {
    MioTheme {
        ReadOnlyTextPage(
            state = ReadOnlyViewerUiState(
                title = "big.log",
                kind = FileKind.Text,
                loading = false,
            ),
            onBack = {},
            onLoadPage = { _, _, _ -> },
        )
    }
}
