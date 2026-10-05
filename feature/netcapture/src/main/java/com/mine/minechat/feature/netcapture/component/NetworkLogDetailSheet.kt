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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.AppSnackbarHost
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.NetworkLogEntry
import com.mine.minechat.feature.netcapture.R
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ── 详情弹层私有尺寸（对齐 MR LogPage 详情区）──
private val SheetContentSideInset = 16.dp
private val SheetContentTopInset = 0.dp
private val SheetContentBottomInset = 8.dp
private val SheetOverviewSpacing = 12.dp
private val SheetHeaderSpacing = 8.dp
private val SheetHeaderItemVertical = 2.dp
private val SheetHeaderDividerVertical = 4.dp
// 导出按钮行右内缩（IconButton 自带内边距，4dp 后图标视觉贴近弹层右上角）
private val SheetExportRowEndInset = 4.dp

/**
 * 请求详情弹层：右上角导出请求体 + 概览 / 请求头 / 请求体 三个 tab（本期不展示响应体——拦截器不触碰响应体，SSE 流式消费不得）。
 * 「请求头」tab 内含请求头 + 响应头两个分区（对齐 MR CombinedHeaderContent）。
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
        // 导出回音宿主必须放 sheet 内部：ModalBottomSheet 是独立窗口层，屏幕级 host 会被盖住
        // （2026-10-02 回音统一，Toast→AppSnackbar）
        val snackbarState = rememberAppSnackbarState()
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
                else -> BodyContent(
                    body = entry.requestBody,
                    emptyHint = stringResource(R.string.netcapture_empty_body),
                )
            }
        }
    }
}

/** 概览：时间 / URL / 方法 / 状态码 / 耗时 / 错误（可选中复制，等宽字体）。 */
@Composable
private fun OverviewContent(entry: NetworkLogEntry) {
    val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault()) }
    SelectionContainer {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = SheetContentSideInset,
                    end = SheetContentSideInset,
                    top = SheetContentTopInset,
                    bottom = SheetContentBottomInset,
                ),
            verticalArrangement = Arrangement.spacedBy(SheetOverviewSpacing),
        ) {
            DetailSection(stringResource(R.string.netcapture_label_time), dateFormat.format(Date(entry.timestamp)))
            DetailSection(stringResource(R.string.netcapture_label_url), entry.url)
            DetailSection(stringResource(R.string.netcapture_label_method), entry.method)
            entry.responseCode?.let {
                DetailSection(stringResource(R.string.netcapture_label_status), it.toString())
            }
            entry.durationMs?.let {
                DetailSection(stringResource(R.string.netcapture_label_duration), stringResource(R.string.netcapture_duration, it))
            }
            entry.error?.let { DetailSection(stringResource(R.string.netcapture_label_error), it) }
        }
    }
}

/** 请求头 + 响应头两分区（敏感头已在采集端打码）；两侧都空时显示占位提示。 */
@Composable
private fun HeadersContent(requestHeaders: Map<String, String>, responseHeaders: Map<String, String>) {
    val hasRequest = requestHeaders.isNotEmpty()
    val hasResponse = responseHeaders.isNotEmpty()
    if (!hasRequest && !hasResponse) {
        SheetEmptyHint(hint = stringResource(R.string.netcapture_empty_headers))
        return
    }
    SelectionContainer {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = SheetContentSideInset,
                    end = SheetContentSideInset,
                    top = SheetContentTopInset,
                    bottom = SheetContentBottomInset,
                ),
            verticalArrangement = Arrangement.spacedBy(SheetHeaderSpacing),
        ) {
            if (hasRequest) {
                Text(
                    text = stringResource(R.string.netcapture_request_headers),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                requestHeaders.forEach { (key, value) -> HeaderItem(key = key, value = value) }
            }
            if (hasResponse) {
                if (hasRequest) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = SheetHeaderDividerVertical))
                }
                Text(
                    text = stringResource(R.string.netcapture_response_headers),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                responseHeaders.forEach { (key, value) -> HeaderItem(key = key, value = value) }
            }
        }
    }
}

/** 请求体：JSON 解析成功 → 折叠树（JsonTree，默认展开前两层）；解析失败或超体积阈值 → 等宽纯文本；为空显示占位提示。 */
@Composable
private fun BodyContent(body: String?, emptyHint: String) {
    if (body.isNullOrBlank()) {
        SheetEmptyHint(hint = emptyHint)
        return
    }
    val jsonElement = rememberJsonElement(body)
    SelectionContainer {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = SheetContentSideInset,
                    end = SheetContentSideInset,
                    top = SheetContentTopInset,
                    bottom = SheetContentBottomInset,
                ),
        ) {
            if (jsonElement != null) {
                JsonTree(json = jsonElement, initialExpandLevel = 2)
            } else {
                Text(text = body, fontFamily = FontFamily.Monospace)
            }
        }
    }
}

/** 弹层空态：居中一句 outline 色提示（对齐 MR EmptyPage）。 */
@Composable
private fun SheetEmptyHint(hint: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight(),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = hint,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.outline,
        )
    }
}

/** 概览一行：labelSmall 次级标签 + 等宽正文。 */
@Composable
private fun DetailSection(label: String, value: String) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = FontFamily.Monospace,
        )
    }
}

/** 头部一条：primary 色 key + 等宽 value。 */
@Composable
private fun HeaderItem(key: String, value: String) {
    Column(modifier = Modifier.padding(vertical = SheetHeaderItemVertical)) {
        Text(
            text = key,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
        )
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
