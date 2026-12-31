package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

// Home 家族 4 个顶层页签（主页 / 桌宠 / 创作库 / 设置）统一公共骨架：
// 自动委托当前 StylePack 的 chromeRenderer.TopLevelPage 渲染。
@Composable
fun TopLevelPage(
    title: String,
    bottomOverlayInset: Dp = 0.dp,
    modifier: Modifier = Modifier,
    topBarActions: @Composable RowScope.() -> Unit = {},
    contentScrollable: Boolean = true,
    collapsible: Boolean = true,
    applyHorizontalPadding: Boolean = true,
    content: @Composable ColumnScope.(topInset: Dp, bottomInset: Dp) -> Unit,
) {
    LocalMioStyleKit.current.chromeRenderer.TopLevelPage(
        title = title,
        bottomOverlayInset = bottomOverlayInset,
        modifier = modifier,
        topBarActions = topBarActions,
        contentScrollable = contentScrollable,
        collapsible = collapsible,
        applyHorizontalPadding = applyHorizontalPadding,
        content = content,
    )
}

@Preview(showBackground = true, widthDp = 400, heightDp = 700)
@Composable
private fun TopLevelPagePreview() {
    MioTheme {
        TopLevelPage(title = "Mio", bottomOverlayInset = 80.dp) { _, _ ->
            CardGroup {
                item(headlineContent = { Text("顶层页面统一骨架预览") })
            }
        }
    }
}
