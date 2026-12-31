package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioSpacing

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun AppSnackbarSuccessPillPreview() {
    MioTheme {
        val state = remember { AppSnackbarState().apply { show("已复制", AppSnackbarType.Success) } }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(MaterialTheme.mioSpacing.l),
            contentAlignment = Alignment.TopCenter,
        ) {
            AppSnackbarHost(state, placement = AppSnackbarPlacement.Top)
        }
    }
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun AppSnackbarErrorPillPreview() {
    MioTheme {
        val state = remember {
            AppSnackbarState().apply { show("网络连接超时，请检查后重试", AppSnackbarType.Error) }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(MaterialTheme.mioSpacing.l),
            contentAlignment = Alignment.TopCenter,
        ) {
            AppSnackbarHost(state, placement = AppSnackbarPlacement.Top)
        }
    }
}

// 超长报错：胶囊内最多 2 行 + 右侧「查看」胶囊，点击弹出可复制详情窗
@Preview(showBackground = true, widthDp = 360)
@Composable
private fun AppSnackbarLongErrorPreview() {
    MioTheme {
        val state = remember {
            AppSnackbarState().apply {
                show(
                    "请求失败：HTTP 500 Internal Server Error（provider=anthropic，model=claude-sonnet-4-5）。" +
                        "服务端返回：upstream connect error or disconnect/reset before headers。" +
                        "请检查服务商地址与密钥后重试。",
                    AppSnackbarType.Error,
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(MaterialTheme.mioSpacing.l),
            contentAlignment = Alignment.TopCenter,
        ) {
            AppSnackbarHost(state, placement = AppSnackbarPlacement.Top)
        }
    }
}
