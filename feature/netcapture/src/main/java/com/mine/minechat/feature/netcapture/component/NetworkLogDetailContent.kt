package com.mine.minechat.feature.netcapture.component

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.NetworkLogEntry
import com.mine.minechat.feature.netcapture.NetworkLogDetailUiState
import com.mine.minechat.feature.netcapture.R

/** 「响应体」页签序号（导出目标跟着它切）。 */
private const val ResponseTabIndex = 3

/** 空态与内容的顶部/底部留白。 */
private val DetailMissingTopInset = 32.dp

/**
 * 请求详情页内容：四页签（概览 / 请求头 / 请求体 / 响应体）+ **顶栏右上角导出**。
 *
 * 导出目标跟当前页签走：响应体页导响应体（`.txt` 原文），其余页导请求体（`.json`）。
 * 页签内容各自滚动、底部留 `segmentTabClearance` 避让悬浮页签条。
 */
@Composable
internal fun NetworkLogDetailContent(uiState: NetworkLogDetailUiState, onBack: () -> Unit) {
    val entry = uiState.entry
    if (entry == null) {
        MissingEntryPage(onBack = onBack)
        return
    }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val snackbarState = rememberAppSnackbarState()
    SettingsTabsPage(
        title = stringResource(R.string.netcapture_detail_title),
        onBack = onBack,
        tabs = listOf(
            stringResource(R.string.netcapture_tab_overview),
            stringResource(R.string.netcapture_tab_headers),
            stringResource(R.string.netcapture_tab_body),
            stringResource(R.string.netcapture_tab_response),
        ),
        selectedTab = tab,
        onTabSelect = { tab = it },
        topBarActions = {
            NetworkLogExportAction(
                entry = entry,
                // 看响应体就导响应体，看别的页导请求体（唯一一个下载按钮，语义跟着内容走）
                target = if (tab == ResponseTabIndex) ExportTarget.Response else ExportTarget.Request,
                snackbarState = snackbarState,
            )
        },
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
            else -> ResponseContent(entry = entry)
        }
    }
}

/** 条目已不在缓冲（被新请求挤出 / 被清空）：不白屏，给一句原因。 */
@Composable
private fun MissingEntryPage(onBack: () -> Unit) {
    SettingsPage(title = stringResource(R.string.netcapture_detail_title), onBack = onBack) {
        Text(
            text = stringResource(R.string.netcapture_detail_missing),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = DetailMissingTopInset),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun NetworkLogDetailContentPreview() {
    MineChatTheme {
        NetworkLogDetailContent(
            uiState = NetworkLogDetailUiState(
                entry = NetworkLogEntry(
                    id = "1",
                    timestamp = System.currentTimeMillis(),
                    method = "POST",
                    url = "https://api.deepseek.com/chat/completions",
                    requestHeaders = mapOf("Authorization" to "Bearer ••••cdef"),
                    requestBody = """{"model":"deepseek-chat","stream":true,"messages":[{"role":"user","content":"你好"}]}""",
                    responseCode = 200,
                    responseHeaders = mapOf("Content-Type" to "text/event-stream"),
                    responseBody = "data: {\"choices\":[{\"delta\":{\"content\":\"你好\"}}]}\n\n",
                    responseBodyBytes = 64,
                    responseBodyDone = true,
                    durationMs = 1234,
                ),
            ),
            onBack = {},
        )
    }
}