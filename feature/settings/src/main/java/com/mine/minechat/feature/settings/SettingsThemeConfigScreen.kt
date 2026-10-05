package com.mine.minechat.feature.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.feature.settings.R
import com.mine.minechat.core.model.CustomTheme
import com.mine.minechat.core.model.ThemeColorMode
import com.mine.minechat.core.model.newCustomThemeTemplate
import com.mine.minechat.feature.settings.component.PresetThemeButtonGroup
import com.mine.minechat.feature.settings.component.ThemeCreateModeDialog
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.LocalDarkMode
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.frozenColorScheme
import com.mine.minechat.core.designsystem.theme.withBakedSchemes
import org.koin.androidx.compose.koinViewModel

// 自定义主题列表项里的四象限色块圆尺寸（私有，仅本文件使用）
private val CustomSwatchSize = 40.dp
private val CustomSwatchCheckSize = 16.dp
private val CustomSwatchSelectedRadius = 10.dp
private val CustomSwatchNormalRadius = 6.dp

// 区内居中灰提示外边距（动态颜色提示 / 自定义主题区块空态——页内区块 in-flow 提示，
// 上方恒有预设网格等其他内容，不适用「整页空态双轴居中」标准，2026-10-02 统一批）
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
 * 页面主体（2026-09-26 ④ A批拆包）：本函数只留骨架分发，三块 UI 各自内聚为私有子件；
 * 动态颜色提示与空列表提示是同构「居中灰提示」，2026-10-02 统一批改用公共 [EmptyStateHint]
 * （私有 CenteredHint 已铲；此处为页内区块 in-flow 提示，外边距 [SectionHintPadding] 保持原观感）。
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

/** 预设主题区块：小标题 + 圆角容器内的主题按钮网格。 */
@Composable
private fun ThemePresetSection(
    themeId: String,
    onThemeSelect: (String) -> Unit,
) {
    Text(
        text = stringResource(R.string.settings_preset_theme),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceBright),
    ) {
        PresetThemeButtonGroup(
            themeId = themeId,
            modifier = Modifier.fillMaxWidth(),
            onChangeTheme = onThemeSelect,
        )
    }
}

/** 自定义主题区块头：小标题 + 右侧「新建」按钮。 */
@Composable
private fun CustomThemeHeaderRow(onCreateClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource(R.string.settings_custom_theme),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        FilledTonalButton(onClick = onCreateClick) {
            Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.settings_add_theme))
        }
    }
}

/** 自定义主题列表：空则灰提示，否则每主题一张 CardGroup 行（色块圆 + 名称 + 编辑/删除）。 */
@Composable
private fun CustomThemeList(
    customThemes: List<CustomTheme>,
    selectedThemeId: String,
    onThemeSelect: (String) -> Unit,
    onEditClick: (String) -> Unit,
    onDeleteRequest: (CustomTheme) -> Unit,
) {
    if (customThemes.isEmpty()) {
        EmptyStateHint(
            text = stringResource(R.string.settings_no_custom_themes),
            modifier = Modifier.padding(SectionHintPadding),
        )
        return
    }
    customThemes.forEach { theme ->
        CardGroup {
            item(
                onClick = { onThemeSelect(theme.id) },
                leadingContent = {
                    CustomThemeSwatch(
                        theme = theme,
                        selected = selectedThemeId == theme.id,
                    )
                },
                headlineContent = {
                    Text(
                        theme.name.ifEmpty { stringResource(R.string.settings_unnamed_theme) }
                    )
                },
                trailingContent = {
                    Row {
                        IconButton(onClick = { onEditClick(theme.id) }) {
                            Icon(AppIcons.Settings_Edit, contentDescription = null)
                        }
                        IconButton(onClick = { onDeleteRequest(theme) }) {
                            Icon(
                                AppIcons.Settings_Delete,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                },
            )
        }
    }
}

/** 自定义主题的四象限色块圆（选中放大中心 + 打勾），读取创建时冻结的色板产物。 */
@Composable
private fun CustomThemeSwatch(
    theme: CustomTheme,
    selected: Boolean,
) {
    val scheme = theme.frozenColorScheme(LocalDarkMode.current) ?: return
    Box(contentAlignment = Alignment.Center) {
        Canvas(
            modifier = Modifier
                .clip(CircleShape)
                .size(CustomSwatchSize),
        ) {
            drawRect(color = scheme.primaryContainer, size = size)
            drawRect(
                color = scheme.secondaryContainer,
                size = size,
                topLeft = Offset(x = size.width / 2, y = 0f),
            )
            drawRect(
                color = scheme.tertiaryContainer,
                size = size,
                topLeft = Offset(x = size.width / 2, y = size.height / 2),
            )
            drawCircle(
                color = scheme.primary,
                radius = if (selected) CustomSwatchSelectedRadius.toPx() else CustomSwatchNormalRadius.toPx(),
                center = Offset(x = size.width / 2, y = size.height / 2),
            )
        }
        if (selected) {
            Icon(
                imageVector = AppIcons.Settings_Check,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(CustomSwatchCheckSize),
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
