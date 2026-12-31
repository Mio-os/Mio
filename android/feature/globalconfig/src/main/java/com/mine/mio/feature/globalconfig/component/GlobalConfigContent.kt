package com.mine.mio.feature.globalconfig.component

import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.SettingsTabsPage
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.feature.globalconfig.GlobalConfigUiState
import com.mine.mio.feature.globalconfig.R
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing

// 底部页签文案。
private val GlobalConfigTabs = listOf(
    R.string.global_config_tab_model,
    R.string.global_config_tab_binding,
)

// 全局配置页内容（无状态，只收 state + actions）：两页签 = HorizontalPager 左右翻页，视口高度恒定，各页签独立竖滚。
@Composable
internal fun GlobalConfigContent(
    state: GlobalConfigUiState,
    onBack: () -> Unit,
    actions: GlobalConfigActions,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    SettingsTabsPage(
        title = stringResource(R.string.global_config_title),
        onBack = onBack,
        tabs = GlobalConfigTabs.map { stringResource(it) },
        selectedTab = tab.coerceIn(GlobalConfigTabs.indices),
        onTabSelect = { tab = it },
    ) { page ->
        GlobalConfigTabPage(page = page, state = state, actions = actions)
    }
}

// 单页签体：weight(1f) 竖滚列 + 页签分区；滚动位置由 Pager 页级状态持有，翻走再翻回不丢。
@Composable
private fun ColumnScope.GlobalConfigTabPage(
    page: Int,
    state: GlobalConfigUiState,
    actions: GlobalConfigActions,
) {
    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            // 骨架无框：水平边距自管（在滚动容器外，静态收口）
            .padding(horizontal = MaterialTheme.mioBaselines.pageSideInset)
            .verticalScroll(rememberScrollState())
            .padding(top = MaterialTheme.mioSpacing.s)
            .padding(top = LocalSettingsTabsTopInset.current, bottom = MaterialTheme.mioBaselines.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.l),
    ) {
        com.mine.mio.core.designsystem.component.LoadableContent(
            loaded = state.loaded,
            placeholder = { com.mine.mio.core.designsystem.component.CardGroupSkeleton(groups = 2, rowsPerGroup = 3) },
        ) {
            when (page) {
                0 -> GlobalModelTab(state = state, actions = actions)
                else -> GlobalBindingTab(state = state, actions = actions)
            }
        }
    }
}

@Preview(showBackground = true, heightDp = 1400)
@Composable
private fun GlobalConfigContentPreview() {
    MioTheme {
        GlobalConfigContent(
            state = GlobalConfigUiState(
                config = SessionConfig(
                    compressTriggerPercent = 75,
                    compressKeepPercent = 40,
                    compressRatio = 30,
                ),
            ),
            onBack = {},
            actions = GlobalConfigActions(),
        )
    }
}
