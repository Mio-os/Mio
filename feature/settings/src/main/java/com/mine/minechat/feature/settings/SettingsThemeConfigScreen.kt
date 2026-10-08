package com.mine.minechat.feature.settings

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
import com.mine.minechat.feature.settings.R
import com.mine.minechat.core.model.CustomTheme
import com.mine.minechat.core.model.ThemeColorMode
import com.mine.minechat.core.model.newCustomThemeTemplate
import com.mine.minechat.feature.settings.component.CustomThemeHeaderRow
import com.mine.minechat.feature.settings.component.CustomThemeList
import com.mine.minechat.feature.settings.component.ThemeCreateModeDialog
import com.mine.minechat.feature.settings.component.ThemePresetSection
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.withBakedSchemes
import org.koin.androidx.compose.koinViewModel

// 动态颜色提示外边距（页内区块 in-flow 提示：上方恒有其他内容，不适用「整页空态双轴居中」标准）
private val SectionHintPadding = 32.dp

/**
 * 主题配置页：上方预设主题网格，下方自定义主题列表（选中 / 编辑 / 删除） + 新建入口。
 * 新建先弹色数选择弹窗（一/两/三色），选定后带模式进创建页。动态颜色开启时隐藏两区块、只提示。
 */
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

    // 删除自定义主题确认：全项目唯一标准 ConfirmDeleteDialog（原手搭 AlertDialog 已收编，2026-09-18）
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

/**
 * 页面主体：只留骨架分发——动态颜色开启时给一句居中灰提示，否则依次排布预设主题区块与
 * 自定义主题区块（两块 UI 各自内聚在 component/ 子件里）。提示走公共 [EmptyStateHint]
 * （页内区块 in-flow 提示，外边距 [SectionHintPadding]）。
 */
@Composable
private fun SettingsThemeConfigScreenContent(
    uiState: SettingsUiState,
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
        Spacer(modifier = Modifier.height(8.dp))
        if (uiState.dynamicColor) {
            EmptyStateHint(
                text = stringResource(R.string.settings_dynamic_color_hint),
                modifier = Modifier.padding(SectionHintPadding),
            )
        } else {
            ThemePresetSection(themeId = uiState.themeId, onThemeSelect = onThemeSelect)
            CustomThemeHeaderRow(onCreateClick = onCreateClick)
            CustomThemeList(
                customThemes = uiState.customThemes,
                selectedThemeId = uiState.themeId,
                onThemeSelect = onThemeSelect,
                onEditClick = onEditClick,
                onDeleteRequest = onDeleteRequest,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsThemeConfigScreenPreview() {
    MineChatTheme {
        SettingsThemeConfigScreenContent(
            uiState = SettingsUiState(
                themeId = "sakura",
                customThemes = listOf(
                    newCustomThemeTemplate(ThemeColorMode.One)
                        .copy(id = "custom-1", name = "我的主题")
                        .withBakedSchemes(),
                    newCustomThemeTemplate(ThemeColorMode.Three)
                        .copy(
                            id = "custom-2",
                            name = "",
                            seedColorsArgb = listOf(0xFF006A60, 0xFF7D5260, 0xFF625B71),
                        )
                        .withBakedSchemes(),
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
