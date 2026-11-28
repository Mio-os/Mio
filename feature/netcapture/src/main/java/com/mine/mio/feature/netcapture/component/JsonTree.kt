package com.mine.mio.feature.netcapture.component

import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.CenteredScrollableBox
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.netcapture.R
import com.mine.mio.feature.netcapture.RequestBodySession
import com.mine.mio.feature.netcapture.RequestBodyState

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
    when (shown) {
        is RequestBodyState.Tree -> JsonTree(shown, session::toggle)
        is RequestBodyState.Raw -> SegmentedBodyText(shown.text, fillPage = true)
        RequestBodyState.Unavailable -> SheetEmptyHint(stringResource(R.string.netcapture_body_unavailable))
        else -> CenteredScrollableBox(Modifier.fillMaxSize()) {
            if (selected) CircularProgressIndicator()
        }
    }
}

@Composable
private fun JsonTree(tree: RequestBodyState.Tree, onToggle: (Int) -> Unit) {
    var opened by rememberSaveable { mutableStateOf<Int?>(null) }
    var showLabel by rememberSaveable { mutableStateOf(false) }
    SelectionContainer {
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = Dimens.pageSideInset),
            contentPadding = PaddingValues(top = LocalSettingsTabsTopInset.current, bottom = Dimens.segmentTabClearance),
        ) {
            items(
                count = tree.visible.size,
                key = { tree.visible[it] },
                contentType = { tree.document.rows[tree.visible[it]].kind },
            ) { position ->
                val index = tree.visible[position]
                JsonTreeRow(
                    row = tree.document.rows[index],
                    expanded = tree.visible.getOrNull(position + 1) == index + 1,
                    onToggle = { onToggle(index) },
                    onOpen = { label -> showLabel = label; opened = index },
                )
            }
        }
    }
    opened?.let { tree.document.rows.getOrNull(it) }?.let { row ->
        ModalBottomSheet(onDismissRequest = { opened = null }) {
            SegmentedBodyText(if (showLabel) row.label.orEmpty() else row.value)
        }
    }
}

@Composable
private fun SegmentedBodyText(text: String, fillPage: Boolean = false) {
    SelectionContainer {
        LazyColumn(
            modifier = if (fillPage) Modifier.fillMaxSize() else Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(
                start = Dimens.pageSideInset,
                end = Dimens.pageSideInset,
                top = if (fillPage) LocalSettingsTabsTopInset.current else 0.dp,
                bottom = Dimens.segmentTabClearance,
            ),
        ) {
            items(count = chunkCount(text), key = { it }) { index ->
                Text(
                    text = textChunk(text, index),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Preview
@Composable
private fun JsonTreePreview() {
    val document = remember { """{"messages":["你好"]}""".byteInputStream().use(::readJsonDocument) }
    MioTheme { JsonTree(RequestBodyState.Tree(document, document.visibleRows(emptySet()))) {} }
}
