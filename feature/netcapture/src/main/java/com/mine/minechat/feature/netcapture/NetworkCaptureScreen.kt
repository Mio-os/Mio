package com.mine.minechat.feature.netcapture

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.NetworkLogEntry
import com.mine.minechat.feature.netcapture.component.NetworkLogCard
import org.koin.androidx.compose.koinViewModel

/**
 * 网络请求抓包页：设置骨架（折叠顶栏 + 右上清空）+ 请求气泡列表，**点气泡进详情子页**
 *（概览 / 请求头 / 请求体 / 响应体 + 顶栏导出；原「点击弹窗」形态已整件删除）。
 * 常开采集：拦截器全程记录（缓冲上限 50 条），本页只是只读窗口；
 * 响应体只在设置 → 偏好 → 调试 →「记录 HTTP 响应体」开启后才采集（流式 SSE 可逐 chunk 查看）。
 */
@Composable
fun NetworkCaptureScreen(
    viewModel: NetworkCaptureViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onEntryClick: (String) -> Unit = {},
) {
    val entries by viewModel.entries.collectAsStateWithLifecycle()

    NetworkCaptureContent(
        entries = entries,
        onBack = onBack,
        onClearClick = viewModel::onClearClick,
        onEntryClick = onEntryClick,
    )
}

@Composable
private fun NetworkCaptureContent(
    entries: List<NetworkLogEntry>,
    onBack: () -> Unit,
    onClearClick: () -> Unit,
    onEntryClick: (String) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.netcapture_title),
        onBack = onBack,
        topBarActions = {
            IconButton(onClick = onClearClick) {
                Icon(
                    imageVector = AppIcons.Clean,
                    contentDescription = stringResource(R.string.netcapture_clear),
                    // 与系统日志页右上「清理」同色（colorScheme.primary，随主题变化）
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(Dimens.iconMedium),
                )
            }
        },
    ) {
        // 页面骨架已含 verticalScroll，列表直接 forEach（缓冲上限 50 条，无需懒加载）
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
            entries.forEach { entry ->
                NetworkLogCard(entry = entry, onClick = { onEntryClick(entry.id) })
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun NetworkCapturePreview() {
    MineChatTheme {
        NetworkCaptureContent(
            entries = listOf(
                NetworkLogEntry(
                    id = "1",
                    timestamp = System.currentTimeMillis(),
                    method = "POST",
                    url = "https://api.deepseek.com/chat/completions",
                    requestHeaders = mapOf("Authorization" to "Bearer ••••cdef"),
                    requestBody = """{"model":"deepseek-chat","stream":true}""",
                    responseCode = 200,
                    responseBody = "data: {\"choices\":[{\"delta\":{\"content\":\"你好\"}}]}\n\n",
                    responseBodyBytes = 64,
                    responseBodyDone = true,
                    durationMs = 1234,
                ),
                NetworkLogEntry(
                    id = "2",
                    timestamp = System.currentTimeMillis(),
                    method = "GET",
                    url = "https://api.openai.com/v1/models",
                ),
                NetworkLogEntry(
                    id = "3",
                    timestamp = System.currentTimeMillis(),
                    method = "POST",
                    url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-pro:streamGenerateContent",
                    responseCode = 429,
                    responseBody = """{"error":{"code":429,"message":"rate limited"}}""",
                    responseBodyBytes = 48,
                    responseBodyDone = true,
                    durationMs = 320,
                ),
            ),
            onBack = {},
            onClearClick = {},
            onEntryClick = {},
        )
    }
}