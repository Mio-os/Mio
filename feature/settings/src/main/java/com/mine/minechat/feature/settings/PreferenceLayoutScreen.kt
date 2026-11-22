package com.mine.minechat.feature.settings

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.PageLayoutMode
import com.mine.minechat.core.model.SidebarMode
import com.mine.minechat.core.model.SurfaceStyleMode
import com.mine.minechat.feature.settings.component.PageLayoutModeChip
import com.mine.minechat.feature.settings.component.SidebarModeChip
import com.mine.minechat.feature.settings.component.SurfaceStyleModeChip
import org.koin.androidx.compose.koinViewModel

// 偏好·布局子页：页面材质（纯色/质感/玻璃）+ 侧边栏模式（覆盖/挤压）+ 导航模式（简洁/进阶）
@Composable
fun PreferenceLayoutScreen(
    viewModel: SettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    PreferenceLayoutScreenContent(
        surfaceStyleMode = uiState.surfaceStyleMode,
        sidebarMode = uiState.sidebarMode,
        pageLayoutMode = uiState.pageLayoutMode,
        onBack = onBack,
        onSurfaceStyleModeSelect = viewModel::onSurfaceStyleModeSelect,
        onSidebarModeSelect = viewModel::onSidebarModeSelect,
        onPageLayoutModeSelect = viewModel::onPageLayoutModeSelect,
    )
}

@Composable
private fun PreferenceLayoutScreenContent(
    surfaceStyleMode: SurfaceStyleMode,
    sidebarMode: SidebarMode,
    pageLayoutMode: PageLayoutMode,
    onBack: () -> Unit,
    onSurfaceStyleModeSelect: (SurfaceStyleMode) -> Unit,
    onSidebarModeSelect: (SidebarMode) -> Unit,
    onPageLayoutModeSelect: (PageLayoutMode) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.settings_group_layout),
        onBack = onBack,
    ) {
        CardGroup {
            item(
                headlineContent = { Text(stringResource(R.string.settings_item_effect_surface_style)) },
                supportingContent = { Text(stringResource(R.string.settings_item_effect_surface_style_desc)) },
                trailingContent = {
                    SurfaceStyleModeChip(current = surfaceStyleMode, onSelect = onSurfaceStyleModeSelect)
                },
            )
            item(
                headlineContent = { Text(stringResource(R.string.settings_item_effect_sidebar_mode)) },
                supportingContent = { Text(stringResource(R.string.settings_item_effect_sidebar_mode_desc)) },
                trailingContent = {
                    SidebarModeChip(current = sidebarMode, onSelect = onSidebarModeSelect)
                },
            )
            item(
                headlineContent = { Text(stringResource(R.string.settings_item_layout_page_mode)) },
                supportingContent = { Text(stringResource(R.string.settings_item_layout_page_mode_desc)) },
                trailingContent = {
                    PageLayoutModeChip(current = pageLayoutMode, onSelect = onPageLayoutModeSelect)
                },
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PreferenceLayoutScreenPreview() {
    MineChatTheme {
        PreferenceLayoutScreenContent(
            surfaceStyleMode = SurfaceStyleMode.Texture,
            sidebarMode = SidebarMode.Overlay,
            pageLayoutMode = PageLayoutMode.Simple,
            onBack = {},
            onSurfaceStyleModeSelect = {},
            onSidebarModeSelect = {},
            onPageLayoutModeSelect = {},
        )
    }
}
