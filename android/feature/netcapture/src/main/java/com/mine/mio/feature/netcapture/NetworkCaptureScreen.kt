package com.mine.mio.feature.netcapture

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.R as DesignR
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.model.NetworkLogEntry
import com.mine.mio.feature.netcapture.component.NetworkLogCard
import org.koin.androidx.compose.koinViewModel

// 网络请求抓包页：设置骨架 + 请求气泡列表，点气泡进详情子页；响应体采集受调试开关控制。
// onEntryClick 带整对象（详情页首帧兜底快照）。
@Composable
fun NetworkCaptureScreen(
    viewModel: NetworkCaptureViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onEntryClick: (NetworkLogEntry) -> Unit = {},
) {
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    val snackbarState = rememberAppSnackbarState()
    LaunchedEffect(viewModel) {
        viewModel.errors.collect { message ->
            snackbarState.show(message, AppSnackbarType.Error)
        }
    }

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
    onEntryClick: (NetworkLogEntry) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.netcapture_title),
        onBack = onBack,
        contentScrollable = entries.isNotEmpty(),
        topBarActions = {
            MioIconButton(onClick = onClearClick) {
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.Clean),
                    contentDescription = stringResource(R.string.netcapture_clear),
                    tint = MaterialTheme.styleColors.colorScheme.primary,
                    modifier = Modifier.size(Dimens.iconMedium),
                )
            }
        },
    ) {
        if (entries.isEmpty()) {
            EmptyStateHint(
                text = stringResource(DesignR.string.common_empty),
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                entries.forEach { entry ->
                    NetworkLogCard(entry = entry, onClick = { onEntryClick(entry) })
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun NetworkCapturePreview() {
    MioTheme {
        NetworkCaptureContent(
            entries = listOf(
                NetworkLogEntry(
                    id = "1",
                    timestamp = System.currentTimeMillis(),
                    method = "POST",
                    url = "https://api.deepseek.com/chat/completions",
                    requestHeaders = mapOf("Authorization" to "Bearer ••••cdef"),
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