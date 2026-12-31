package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

// 页签式设置/编辑页统一骨架：委托当前 StylePack 的 chromeRenderer.SettingsTabsPage 渲染。
@Composable
fun SettingsTabsPage(
    title: String,
    onBack: () -> Unit,
    tabs: List<String>? = null,
    selectedTab: Int = 0,
    onTabSelect: (Int) -> Unit = {},
    topBarActions: @Composable RowScope.() -> Unit = {},
    bottomBarLeading: (@Composable () -> Unit)? = null,
    bottomBarTrailing: (@Composable () -> Unit)? = null,
    maxVisibleTabs: Int = DefaultVisibleTabs,
    contentSwipeEnabled: Boolean = true,
    content: @Composable ColumnScope.(Int) -> Unit,
) {
    LocalMioStyleKit.current.chromeRenderer.SettingsTabsPage(
        title = title,
        onBack = onBack,
        tabs = tabs,
        selectedTab = selectedTab,
        onTabSelect = onTabSelect,
        topBarActions = topBarActions,
        bottomBarLeading = bottomBarLeading,
        bottomBarTrailing = bottomBarTrailing,
        maxVisibleTabs = maxVisibleTabs,
        contentSwipeEnabled = contentSwipeEnabled,
        content = content,
    )
}

@Preview(showBackground = true)
@Composable
private fun SettingsTabsPagePreview() {
    MioTheme {
        SettingsTabsPage(
            title = "条目详情",
            tabs = listOf("基础", "激活", "其他"),
            selectedTab = 0,
            onTabSelect = {},
            onBack = {},
        ) { _ ->
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(
                        start = MaterialTheme.mioBaselines.pageSideInset,
                        end = MaterialTheme.mioBaselines.pageSideInset,
                        top = LocalSettingsTabsTopInset.current,
                        bottom = MaterialTheme.mioBaselines.segmentTabClearance,
                    ),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m),
            ) {
                EditorTextField(label = "名称", value = "示例条目", onValueChange = {})
                EditorTextField(label = "内容", value = "多行文本", onValueChange = {}, minLines = 6)
            }
        }
    }
}
