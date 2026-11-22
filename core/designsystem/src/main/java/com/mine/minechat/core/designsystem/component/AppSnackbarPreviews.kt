package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

@Preview(showBackground = true)
@Composable
private fun AppSnackbarHostPreview() {
    MineChatTheme {
        // 预填一条（show 非挂起，可在 remember 初始化时调用），静态预览即可见
        val state = remember { AppSnackbarState().apply { show("导入成功", AppSnackbarType.Success) } }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(Dimens.spacingL),
            contentAlignment = Alignment.BottomCenter,
        ) {
            AppSnackbarHost(state)
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun AppSnackbarStackPreview() {
    MineChatTheme {
        val state = remember {
            AppSnackbarState().apply {
                show("网络连接超时，请检查后重试", AppSnackbarType.Error)
                show("已保存", AppSnackbarType.Success)
                show("打开失败", AppSnackbarType.Error)
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(Dimens.spacingL),
            contentAlignment = Alignment.TopCenter,
        ) {
            AppSnackbarHost(state, placement = AppSnackbarPlacement.Top)
        }
    }
}

// 长报错：收起态 3 行 + 「详情」（超行数才出）
@Preview(showBackground = true, widthDp = 360)
@Composable
private fun AppSnackbarLongErrorPreview() {
    MineChatTheme {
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
                .padding(Dimens.spacingL),
            contentAlignment = Alignment.TopCenter,
        ) {
            AppSnackbarHost(state, placement = AppSnackbarPlacement.Top)
        }
    }
}

// 展开态模拟用户已经点开详情。
@Preview(showBackground = true, widthDp = 360)
@Composable
private fun AppSnackbarExpandedPreview() {
    MineChatTheme {
        val state = remember {
            AppSnackbarState().apply {
                show("请求失败：HTTP 500。服务端返回 upstream connect error。", AppSnackbarType.Error)
                current?.let(::toggleExpanded)
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(Dimens.spacingL),
            contentAlignment = Alignment.TopCenter,
        ) {
            AppSnackbarHost(state, placement = AppSnackbarPlacement.Top)
        }
    }
}
