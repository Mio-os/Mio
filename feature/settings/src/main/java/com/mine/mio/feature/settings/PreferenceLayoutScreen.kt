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
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.PageLayoutMode
import com.mine.mio.core.model.SidebarMode
import com.mine.mio.core.model.SurfaceStyleMode
import com.mine.mio.feature.settings.component.PageLayoutModeChip
import com.mine.mio.feature.settings.component.SidebarModeChip
import com.mine.mio.feature.settings.component.StyleKitChip
import com.mine.mio.feature.settings.component.SurfaceStyleModeChip
import org.koin.androidx.compose.koinViewModel

// 偏好·布局子页：界面风格骨相 + 页面材质（纯色/质感/玻璃）+ 侧边栏模式（覆盖/挤压）+ 导航模式（简洁/进阶）
@Composable
fun PreferenceLayoutScreen(
    viewModel: SettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    PreferenceLayoutScreenContent(
        styleKitId = uiState.styleKitId,
        surfaceStyleMode = uiState.surfaceStyleMode,
        sidebarMode = uiState.sidebarMode,
        pageLayoutMode = uiState.pageLayoutMode,
        onBack = onBack,
        onStyleKitSelect = viewModel::onStyleKitSelect,
        onSurfaceStyleModeSelect = viewModel::onSurfaceStyleModeSelect,
        onSidebarModeSelect = viewModel::onSidebarModeSelect,
        onPageLayoutModeSelect = viewModel::onPageLayoutModeSelect,
    )
}

@Composable
private fun PreferenceLayoutScreenContent(
    styleKitId: String,
    surfaceStyleMode: SurfaceStyleMode,
    sidebarMode: SidebarMode,
    pageLayoutMode: PageLayoutMode,
    onBack: () -> Unit,
    onStyleKitSelect: (String) -> Unit,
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
                headlineContent = { Text(stringResource(R.string.settings_item_layout_style_kit)) },
                supportingContent = { Text(stringResource(R.string.settings_item_layout_style_kit_desc)) },
                trailingContent = {
                    StyleKitChip(currentId = styleKitId, onSelect = onStyleKitSelect)
                },
            )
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
    MioTheme {
        PreferenceLayoutScreenContent(
            styleKitId = EffectSettings.DEFAULT_STYLE_KIT_ID,
            surfaceStyleMode = SurfaceStyleMode.Texture,
            sidebarMode = SidebarMode.Overlay,
            pageLayoutMode = PageLayoutMode.Simple,
            onBack = {},
            onStyleKitSelect = {},
            onSurfaceStyleModeSelect = {},
            onSidebarModeSelect = {},
            onPageLayoutModeSelect = {},
        )
    }
}
