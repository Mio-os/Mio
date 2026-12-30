package com.mine.mio.feature.settings

import android.os.Build
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.theme.ColorCatalogFacade
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.ThemeColorMode
import com.mine.mio.core.model.ThemeSettings
import com.mine.mio.core.model.newCustomThemeTemplate
import com.mine.mio.feature.settings.component.ColorPolicyNoticeBanner
import com.mine.mio.feature.settings.component.CustomThemeHeaderRow
import com.mine.mio.feature.settings.component.CustomThemeList
import com.mine.mio.feature.settings.component.ThemeCreateModeDialog
import com.mine.mio.feature.settings.component.ThemePresetSection
import org.koin.androidx.compose.koinViewModel
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioSpacing

// 动态颜色提示外边距（页内区块 in-flow 提示用）
private val SectionHintPadding = 32.dp

// 主题配置页：预设主题网格 + 自定义主题列表 + 新建入口；动态颜色开启时只留提示。
// 页面直接消费全局 MioTheme 实时换色，各主题圆块各自沿用自身固定色。
@Composable
fun SettingsThemeConfigScreen(
    viewModel: SettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onCreateClick: (ThemeColorMode) -> Unit = {},
    onEditClick: (String) -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var deletingTheme by remember { mutableStateOf<CustomTheme?>(null) }
    var showModeDialog by remember { mutableStateOf(false) }

    SettingsThemeConfigScreenContent(
        uiState = uiState,
        colorCatalog = viewModel.colorCatalog,
        onBack = onBack,
        onThemeSelect = viewModel::onThemeIdSelect,
        onCreateClick = { showModeDialog = true },
        onEditClick = onEditClick,
        onDeleteRequest = { deletingTheme = it },
    )

    if (showModeDialog) {
        ThemeCreateModeDialog(
            onSelect = { mode ->
                showModeDialog = false
                onCreateClick(mode)
            },
            onDismiss = { showModeDialog = false },
        )
    }

    deletingTheme?.let { theme ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.settings_theme_delete_title),
            message = stringResource(R.string.settings_theme_delete_message),
            onDismiss = { deletingTheme = null },
            onConfirm = {
                viewModel.onDeleteCustomTheme(theme)
                deletingTheme = null
            },
        )
    }
}

// 页面主体：骨架分发——动态颜色提示 / 预设主题区块 / 自定义主题区块
@Composable
private fun SettingsThemeConfigScreenContent(
    uiState: SettingsUiState,
    colorCatalog: ColorCatalogFacade? = null,
    onBack: () -> Unit,
    onThemeSelect: (String) -> Unit,
    onCreateClick: () -> Unit,
    onEditClick: (String) -> Unit,
    onDeleteRequest: (CustomTheme) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.settings_theme),
        onBack = onBack,
    ) {
        Spacer(modifier = Modifier.height(MaterialTheme.mioSpacing.s))
        ColorPolicyNoticeBanner(policy = LocalMioStyleKit.current.colorPolicy)
        val effectiveDynamicColor = uiState.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        if (effectiveDynamicColor) {
            EmptyStateHint(
                text = stringResource(R.string.settings_dynamic_color_hint),
                modifier = Modifier.padding(SectionHintPadding),
            )
        } else {
            ThemePresetSection(
                themeId = uiState.themeId,
                onThemeSelect = onThemeSelect,
                colorCatalog = colorCatalog,
            )
            CustomThemeHeaderRow(onCreateClick = onCreateClick)
            CustomThemeList(
                customThemes = uiState.customThemes,
                selectedThemeId = uiState.themeId,
                onThemeSelect = onThemeSelect,
                onEditClick = onEditClick,
                onDeleteRequest = onDeleteRequest,
                colorCatalog = colorCatalog,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsThemeConfigScreenPreview() {
    MioTheme {
        SettingsThemeConfigScreenContent(
            uiState = SettingsUiState(
                themeId = ThemeSettings.DEFAULT_THEME_ID,
                customThemes = listOf(
                    newCustomThemeTemplate(ThemeColorMode.One)
                        .copy(id = "custom-1", name = "我的主题"),
                    newCustomThemeTemplate(ThemeColorMode.Three)
                        .copy(
                            id = "custom-2",
                            name = "",
                            seedColorsArgb = listOf(0xFF006A60, 0xFF7D5260, 0xFF625B71),
                        ),
                ),
            ),
            onBack = {},
            onThemeSelect = {},
            onCreateClick = {},
            onEditClick = {},
            onDeleteRequest = {},
        )
    }
}
