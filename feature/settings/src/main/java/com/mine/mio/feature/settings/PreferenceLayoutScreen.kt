package com.mine.mio.feature.settings

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.SidebarMode
import com.mine.mio.feature.settings.component.SidebarModeChip
import org.koin.androidx.compose.koinViewModel

// 偏好·布局子页：纯交互布局项（侧边栏模式：覆盖 / 挤压）；风格与材质统一收口在「外观」页
@Composable
fun PreferenceLayoutScreen(
    viewModel: SettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    PreferenceLayoutScreenContent(
        sidebarMode = uiState.sidebarMode,
        onBack = onBack,
        onSidebarModeSelect = viewModel::onSidebarModeSelect,
    )
}

@Composable
private fun PreferenceLayoutScreenContent(
    sidebarMode: SidebarMode,
    onBack: () -> Unit,
    onSidebarModeSelect: (SidebarMode) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.settings_group_layout),
        onBack = onBack,
    ) {
        CardGroup {
            item(
                headlineContent = { Text(stringResource(R.string.settings_item_effect_sidebar_mode)) },
                supportingContent = { Text(stringResource(R.string.settings_item_effect_sidebar_mode_desc)) },
                trailingContent = {
                    SidebarModeChip(current = sidebarMode, onSelect = onSidebarModeSelect)
                },
                onClick = {
                    val entries = SidebarMode.entries
                    onSidebarModeSelect(entries[(entries.indexOf(sidebarMode) + 1) % entries.size])
                },
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PreferenceLayoutScreenPreview() {
    MioTheme {
        PreferenceLayoutScreenContent(
            sidebarMode = SidebarMode.Overlay,
            onBack = {},
            onSidebarModeSelect = {},
        )
    }
}
