package com.mine.mio.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.WheelSheet
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatBackgroundSettings
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.CustomFontGroup
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.FontSettings
import com.mine.mio.core.model.SurfacePackRecipe
import com.mine.mio.core.model.SurfacePackRecipes
import com.mine.mio.core.model.ThemeSettings
import com.mine.mio.feature.settings.component.VisualColorGroup
import com.mine.mio.feature.settings.component.VisualEffectGroup
import com.mine.mio.feature.settings.component.VisualEnvironmentGroup
import com.mine.mio.feature.settings.component.VisualPersonalGroup
import com.mine.mio.feature.settings.component.VisualStyleSection
import com.mine.mio.feature.settings.component.fontWeightLabelRes
import org.koin.androidx.compose.koinViewModel

// 偏好·外观子页（与 PC 端 4 层正交外观架构 1:1 对齐）：
// 1. 外观明暗（全局共用） / 2. UI 风格（骨架预览 + 按风格独立材质微调） / 3. 外置主题配色 / 4. 外置背景与字体 + 动效
@Composable
fun PreferenceVisualScreen(
    viewModel: SettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onThemeConfigClick: () -> Unit = {},
    onFontConfigClick: () -> Unit = {},
    onBackgroundClick: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var showFontSizeSheet by remember { mutableStateOf(false) }
    var showFontWeightSheet by remember { mutableStateOf(false) }
    PreferenceVisualScreenContent(
        colorMode = uiState.colorMode,
        styleKitId = uiState.styleKitId,
        activeSurfaceRecipe = uiState.activeSurfaceRecipe,
        isSurfaceCustomized = uiState.isSurfaceCustomized,
        dynamicColor = uiState.dynamicColor,
        themeId = uiState.themeId,
        customThemes = uiState.customThemes,
        chatBackground = uiState.chatBackground,
        fontSize = uiState.fontSize,
        fontWeight = uiState.fontWeight,
        fontGroupId = uiState.fontGroupId,
        customFontGroups = uiState.customFontGroups,
        avatarSurge = uiState.avatarSurge,
        messageAnimation = uiState.messageAnimation,
        scrollBounce = uiState.scrollBounce,
        onBack = onBack,
        onColorModeSelect = viewModel::onColorModeSelect,
        onStyleKitSelect = viewModel::onStyleKitSelect,
        onSurfacePresetSelect = viewModel::onStyleSurfacePresetSelect,
        onUpdateStyleSurface = viewModel::onUpdateStyleSurface,
        onResetStyleSurface = viewModel::onResetStyleSurface,
        onDynamicColorToggle = viewModel::onDynamicColorToggle,
        onAvatarSurgeToggle = viewModel::onAvatarSurgeToggle,
        onMessageAnimationToggle = viewModel::onMessageAnimationToggle,
        onScrollBounceToggle = viewModel::onScrollBounceToggle,
        onThemeConfigClick = onThemeConfigClick,
        onBackgroundClick = onBackgroundClick,
        onFontConfigClick = onFontConfigClick,
        onFontSizeClick = { showFontSizeSheet = true },
        onFontWeightClick = { showFontWeightSheet = true },
    )

    if (showFontSizeSheet) {
        WheelSheet(
            title = stringResource(R.string.settings_item_font_size),
            entries = (FontSettings.MIN_FONT_SIZE..FontSettings.MAX_FONT_SIZE).map(Int::toString),
            initialIndex = uiState.fontSize - FontSettings.MIN_FONT_SIZE,
            onConfirm = { index ->
                viewModel.onFontSizeSelect(FontSettings.MIN_FONT_SIZE + index)
                showFontSizeSheet = false
            },
            onDismiss = { showFontSizeSheet = false },
        )
    }

    if (showFontWeightSheet) {
        WheelSheet(
            title = stringResource(R.string.settings_item_font_weight),
            entries = FontSettings.FONT_WEIGHTS.map { stringResource(fontWeightLabelRes(it)) },
            initialIndex = FontSettings.FONT_WEIGHTS.indexOf(uiState.fontWeight).coerceAtLeast(0),
            onConfirm = { index ->
                viewModel.onFontWeightSelect(FontSettings.FONT_WEIGHTS[index])
                showFontWeightSheet = false
            },
            onDismiss = { showFontWeightSheet = false },
        )
    }
}

@Composable
private fun PreferenceVisualScreenContent(
    colorMode: ColorMode = ColorMode.System,
    styleKitId: String = EffectSettings.DEFAULT_STYLE_KIT_ID,
    activeSurfaceRecipe: SurfacePackRecipe = SurfacePackRecipes.defaultForStyleKit(styleKitId),
    isSurfaceCustomized: Boolean = false,
    dynamicColor: Boolean,
    themeId: String = ThemeSettings.DEFAULT_THEME_ID,
    customThemes: List<CustomTheme> = emptyList(),
    chatBackground: ChatBackgroundSettings = ChatBackgroundSettings(),
    fontSize: Int,
    fontWeight: Int,
    fontGroupId: String,
    customFontGroups: List<CustomFontGroup>,
    avatarSurge: Boolean,
    messageAnimation: Boolean,
    scrollBounce: Boolean,
    onBack: () -> Unit,
    onColorModeSelect: (ColorMode) -> Unit = {},
    onStyleKitSelect: (String) -> Unit = {},
    onSurfacePresetSelect: (String) -> Unit = {},
    onUpdateStyleSurface: (SurfacePackRecipe) -> Unit = {},
    onResetStyleSurface: () -> Unit = {},
    onDynamicColorToggle: (Boolean) -> Unit,
    onAvatarSurgeToggle: (Boolean) -> Unit,
    onMessageAnimationToggle: (Boolean) -> Unit,
    onScrollBounceToggle: (Boolean) -> Unit,
    onThemeConfigClick: () -> Unit,
    onBackgroundClick: () -> Unit = {},
    onFontConfigClick: () -> Unit,
    onFontSizeClick: () -> Unit,
    onFontWeightClick: () -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.settings_group_visual),
        onBack = onBack,
    ) {
        VisualEnvironmentGroup(
            colorMode = colorMode,
            onColorModeSelect = onColorModeSelect,
        )
        VisualStyleSection(
            styleKitId = styleKitId,
            activeSurfaceRecipe = activeSurfaceRecipe,
            isSurfaceCustomized = isSurfaceCustomized,
            onStyleKitSelect = onStyleKitSelect,
            onSurfacePresetSelect = onSurfacePresetSelect,
            onUpdateStyleSurface = onUpdateStyleSurface,
            onResetStyleSurface = onResetStyleSurface,
        )
        VisualColorGroup(
            dynamicColor = dynamicColor,
            themeId = themeId,
            customThemes = customThemes,
            onDynamicColorToggle = onDynamicColorToggle,
            onThemeConfigClick = onThemeConfigClick,
        )
        VisualPersonalGroup(
            chatBackground = chatBackground,
            fontSize = fontSize,
            fontWeight = fontWeight,
            fontGroupId = fontGroupId,
            customFontGroups = customFontGroups,
            onBackgroundClick = onBackgroundClick,
            onFontConfigClick = onFontConfigClick,
            onFontSizeClick = onFontSizeClick,
            onFontWeightClick = onFontWeightClick,
        )
        VisualEffectGroup(
            avatarSurge = avatarSurge,
            messageAnimation = messageAnimation,
            scrollBounce = scrollBounce,
            onAvatarSurgeToggle = onAvatarSurgeToggle,
            onMessageAnimationToggle = onMessageAnimationToggle,
            onScrollBounceToggle = onScrollBounceToggle,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun PreferenceVisualScreenPreview() {
    MioTheme {
        PreferenceVisualScreenContent(
            dynamicColor = false,
            fontSize = 16,
            fontWeight = 400,
            fontGroupId = "serif",
            customFontGroups = emptyList(),
            avatarSurge = true,
            messageAnimation = true,
            scrollBounce = false,
            onBack = {},
            onDynamicColorToggle = {},
            onAvatarSurgeToggle = {},
            onMessageAnimationToggle = {},
            onScrollBounceToggle = {},
            onThemeConfigClick = {},
            onFontConfigClick = {},
            onFontSizeClick = {},
            onFontWeightClick = {},
        )
    }
}
