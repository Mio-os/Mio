package com.mine.minechat.feature.settings

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.component.SettingsTabsPage

@Composable
fun ProviderHubScreen(
    onBack: () -> Unit,
    generalActions: @Composable RowScope.() -> Unit,
    general: @Composable () -> Unit,
    images: @Composable () -> Unit,
    onVoice: () -> Unit,
) {
    var selected by rememberSaveable { mutableIntStateOf(0) }
    SettingsTabsPage(
        title = "提供商", onBack = onBack, tabs = listOf("通用模型", "图片配置", "语音"),
        selectedTab = selected, onTabSelect = { selected = it },
        topBarActions = { if (selected == 0) generalActions() },
    ) { page ->
        when (page) {
            0 -> general()
            1 -> images()
            2 -> EntityCard(title = "语音配置", subtitle = "语音识别与合成", onClick = onVoice)
        }
    }
}

@Preview
@Composable
private fun ProviderHubPreview() = ProviderHubScreen({}, {}, { Text("通用模型") }, {}, {})
