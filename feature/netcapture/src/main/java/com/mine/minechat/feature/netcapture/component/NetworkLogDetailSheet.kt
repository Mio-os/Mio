package com.mine.minechat.feature.netcapture.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.AppSnackbarHost
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.NetworkLogEntry
import com.mine.minechat.feature.netcapture.R
import kotlinx.coroutines.launch

// ── 详情弹层外壳私有尺寸 ──
// 导出按钮行右内缩（IconButton 自带内边距，4dp 后图标视觉贴近弹层右上角）
private val SheetExportRowEndInset = 4.dp

/**
 * 请求详情弹层：右上角导出请求体 + 概览 / 请求头 / 请求体 / 响应体 四个 tab。
 * 「请求头」tab 内含请求头 + 响应头两个分区（对齐 MR CombinedHeaderContent）；
 * 「响应体」tab 由调试开关「记录 HTTP 响应体」决定有无内容（流式 SSE 可逐 chunk 查看，见 ResponseContent）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NetworkLogDetailSheet(entry: NetworkLogEntry, onDismiss: () -> Unit) {
    // alpha28 迁移：skipPartiallyExpanded=true ≙ 只留 Hidden/Expanded 两档
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        // 导出回音宿主必须放 sheet 内部：ModalBottomSheet 是独立窗口层，屏幕级宿主（app 根层的
        // AppSnackbarRoot）会被它盖住 ⇒ 本层自挂一个**本地** state + Bottom 宿主。
        // 全局单宿主化：这里刻意不用 rememberAppSnackbarState（那会拿到全局态，
        // 与根层宿主重复渲染同一份），改用 remember { AppSnackbarState() } 的层内私有态。
        val snackbarState = remember { AppSnackbarState() }
        Box(Modifier.fillMaxWidth()) {
            NetworkLogDetail(entry = entry, snackbarState = snackbarState)
            AppSnackbarHost(snackbarState, modifier = Modifier.align(Alignment.BottomCenter))
        }
    }
}

@Composable
private fun NetworkLogDetail(entry: NetworkLogEntry, snackbarState: AppSnackbarState) {
    val tabs = listOf(
        stringResource(R.string.netcapture_tab_overview),
        stringResource(R.string.netcapture_tab_headers),
        stringResource(R.string.netcapture_tab_body),
        stringResource(R.string.netcapture_tab_response),
    )
    val pagerState = rememberPagerState(pageCount = { tabs.size })
    val scope = rememberCoroutineScope()

    Column(modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
        // 右上角：导出当前请求体（SAF 存盘，见 NetworkLogExportButton）
        Row(
            modifier = Modifier.fillMaxWidth().padding(end = SheetExportRowEndInset),
            horizontalArrangement = Arrangement.End,
        ) { NetworkLogExportButton(entry = entry, snackbarState = snackbarState) }
        PrimaryTabRow(
            selectedTabIndex = pagerState.currentPage,
            // ModalBottomSheet 默认容器色是 surfaceContainerLow → 页签行对齐弹层背景
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            tabs.forEachIndexed { index, title ->
                Tab(
                    selected = pagerState.currentPage == index,
                    onClick = { scope.launch { pagerState.animateScrollToPage(index) } },
                    text = { Text(title) },
                )
            }
        }
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalAlignment = Alignment.Top,
        ) { page ->
            when (page) {
                0 -> OverviewContent(entry = entry)
                1 -> HeadersContent(
                    requestHeaders = entry.requestHeaders,
                    responseHeaders = entry.responseHeaders,
                )
                2 -> BodyContent(
                    body = entry.requestBody,
                    emptyHint = stringResource(R.string.netcapture_empty_body),
                    truncated = entry.requestBodyTruncated,
                )
                else -> ResponseContent(entry = entry, snackbarState = snackbarState)
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun NetworkLogDetailPreview() {
    MineChatTheme {
        NetworkLogDetail(
            entry = NetworkLogEntry(
                id = "1",
                timestamp = System.currentTimeMillis(),
                method = "POST",
                url = "https://api.deepseek.com/chat/completions",
                requestHeaders = mapOf(
                    "Authorization" to "Bearer ••••cdef",
                    "Content-Type" to "application/json",
                ),
                requestBody = """{"model":"deepseek-chat","stream":true,"messages":[{"role":"user","content":"你好"}]}""",
                responseCode = 200,
                responseHeaders = mapOf("Content-Type" to "text/event-stream"),
                durationMs = 1234,
            ),
            snackbarState = rememberAppSnackbarState(),
        )
    }
}
