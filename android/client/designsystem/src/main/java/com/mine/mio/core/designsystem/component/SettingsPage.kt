package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

// 设置页统一骨架：委托当前 StylePack 的 chromeRenderer.SettingsPage 渲染。
@Composable
fun SettingsPage(
    title: String,
    onBack: () -> Unit,
    bottomBar: (@Composable () -> Unit)? = null,
    topBarActions: @Composable RowScope.() -> Unit = {},
    contentScrollable: Boolean = true,
    collapsible: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    LocalMioStyleKit.current.chromeRenderer.SettingsPage(
        title = title,
        onBack = onBack,
        bottomBar = bottomBar,
        topBarActions = topBarActions,
        contentScrollable = contentScrollable,
        collapsible = collapsible,
        content = content,
    )
}

@Preview(showBackground = true)
@Composable
private fun SettingsPagePreview() {
    MioTheme {
        SettingsPage(title = "偏好设置", onBack = {}) {
            CardGroup(title = { Text("示例分组") }) {
                item(headlineContent = { Text("条目一") })
                item(headlineContent = { Text("条目二") })
            }
        }
    }
}
