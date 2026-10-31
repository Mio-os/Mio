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

/**
 * 提示条 `@Preview` 集（自 AppSnackbarContent.kt 拆出守 300 硬门）：
 * 绿条（底部宿主）/ 红条（顶部宿主）/ 长报错（收起 3 行 + 「详情」）。
 * 静态预览画不出计时与点击，固定/展开态以 entry 预置模拟（见第三个预览）。
 */
@Preview(showBackground = true)
@Composable
private fun AppSnackbarHostPreview() {
    MineChatTheme {
        // 预填一条（show 非挂起，可在 remember 初始化时调用），静态预览即可见
        val state = remember { AppSnackbarState().apply { show("导入成功") } }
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
private fun AppSnackbarErrorTopPreview() {
    MineChatTheme {
        val state = remember {
            AppSnackbarState().apply { show("网络连接超时，请检查后重试", AppSnackbarType.Error) }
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

/** 长报错：收起态 3 行 + 「详情」在真机/预览里可见（超行数才出）。 */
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

/** 固定 + 展开态（预置两态模拟用户已点「详情」）：footer 显示「已固定」+「收起」。 */
@Preview(showBackground = true, widthDp = 360)
@Composable
private fun AppSnackbarPinnedExpandedPreview() {
    MineChatTheme {
        val state = remember {
            AppSnackbarState().apply {
                show("请求失败：HTTP 500。服务端返回 upstream connect error。", AppSnackbarType.Error)
                pin()
                toggleExpanded()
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
