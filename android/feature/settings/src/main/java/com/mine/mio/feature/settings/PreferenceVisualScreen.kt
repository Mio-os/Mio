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
import com.mine.mio.core.designsystem.theme.ColorCatalogFacade
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.DevStylePackController
import com.mine.mio.core.model.ChatBackgroundSettings
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.FontSettings
import com.mine.mio.core.model.NodeBackground
import com.mine.mio.core.model.StyleTuningValue
import com.mine.mio.core.model.ThemeSettings
import com.mine.mio.feature.settings.component.VisualColorGroup
import com.mine.mio.feature.settings.component.VisualEffectGroup
import com.mine.mio.feature.settings.component.VisualPersonalGroup
import com.mine.mio.feature.settings.component.VisualStyleSection
import com.mine.mio.feature.settings.component.fontWeightLabelRes
import org.koin.androidx.compose.koinViewModel

// 偏好·外观子页：UI 风格与声明式微调 / 主题配色 / 背景与阅读排版 / 动效（颜色模式保留在设置主页·通用设置唯一入口）。
@Composable
fun PreferenceVisualScreen(
    viewModel: SettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onThemeConfigClick: () -> Unit = {},
    onBackgroundClick: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var showFontSizeSheet by remember { mutableStateOf(false) }
    var showFontWeightSheet by remember { mutableStateOf(false) }
    PreferenceVisualScreenContent(
        styleKitId = uiState.styleKitId,
        styleTuningByStyleKit = uiState.styleTuningByStyleKit,
        colorMode = uiState.colorMode,
        dynamicColor = uiState.dynamicColor,
        themeId = uiState.themeId,
        customThemes = uiState.customThemes,
        colorCatalog = viewModel.colorCatalog,
        devStylePackController = viewModel.devStylePackController,
        chatBackground = uiState.chatBackground,
        nodeBackground = uiState.nodeBackground,
        fontSize = uiState.fontSize,
        fontWeight = uiState.fontWeight,
        avatarSurge = uiState.avatarSurge,
        messageAnimation = uiState.messageAnimation,
        scrollBounce = uiState.scrollBounce,
        onBack = onBack,
        onStyleKitSelect = viewModel::onStyleKitSelect,
        onUpdateStyleTuning = viewModel::onUpdateStyleTuning,
        onResetStyleTuning = viewModel::onResetStyleTuning,
        onDynamicColorToggle = viewModel::onDynamicColorToggle,
        onAvatarSurgeToggle = viewModel::onAvatarSurgeToggle,
        onMessageAnimationToggle = viewModel::onMessageAnimationToggle,
        onScrollBounceToggle = viewModel::onScrollBounceToggle,
        onThemeConfigClick = onThemeConfigClick,
        onBackgroundClick = onBackgroundClick,
        onFontSizeClick = { showFontSizeSheet = true },
        onFontWeightClick = { showFontWeightSheet = true },
    )

    if (showFontSizeSheet) {
        WheelSheet(
            title = stringResource(R.string.settings_item_font_size),
            entries = (FontSettings.MIN_FONT_SIZE..FontSettings.MAX_FONT_SIZE).map(Int::toString),
            initialIndex = (uiState.fontSize - FontSettings.MIN_FONT_SIZE).coerceIn(
                0,
                FontSettings.MAX_FONT_SIZE - FontSettings.MIN_FONT_SIZE,
            ),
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
    styleKitId: String = EffectSettings.DEFAULT_STYLE_KIT_ID,
    styleTuningByStyleKit: Map<String, Map<String, StyleTuningValue>> = emptyMap(),
    colorMode: ColorMode = ColorMode.System,
    dynamicColor: Boolean,
    themeId: String = ThemeSettings.DEFAULT_THEME_ID,
    customThemes: List<CustomTheme> = emptyList(),
    colorCatalog: ColorCatalogFacade? = null,
    devStylePackController: DevStylePackController? = null,
    chatBackground: ChatBackgroundSettings = ChatBackgroundSettings(),
    nodeBackground: NodeBackground = NodeBackground(),
    fontSize: Int,
    fontWeight: Int,
    avatarSurge: Boolean,
    messageAnimation: Boolean,
    scrollBounce: Boolean,
    onBack: () -> Unit,
    onStyleKitSelect: (String) -> Unit = {},
    onUpdateStyleTuning: (String, StyleTuningValue) -> Unit = { _, _ -> },
    onResetStyleTuning: () -> Unit = {},
    onDynamicColorToggle: (Boolean) -> Unit,
    onAvatarSurgeToggle: (Boolean) -> Unit,
    onMessageAnimationToggle: (Boolean) -> Unit,
    onScrollBounceToggle: (Boolean) -> Unit,
    onThemeConfigClick: () -> Unit,
    onBackgroundClick: () -> Unit = {},
    onFontSizeClick: () -> Unit,
    onFontWeightClick: () -> Unit,
) {
    val themeSettings = remember(colorMode, themeId, dynamicColor, customThemes) {
        ThemeSettings(
            colorMode = colorMode,
            themeId = themeId,
            dynamicColor = dynamicColor,
            customThemes = customThemes,
        )
    }
    SettingsPage(
        title = stringResource(R.string.settings_group_visual),
        onBack = onBack,
    ) {
        VisualStyleSection(
            styleKitId = styleKitId,
            styleTuningByStyleKit = styleTuningByStyleKit,
            themeSettings = themeSettings,
            onStyleKitSelect = onStyleKitSelect,
            onUpdateStyleTuning = onUpdateStyleTuning,
            onResetStyleTuning = onResetStyleTuning,
            colorCatalog = colorCatalog,
            devStylePackController = devStylePackController,
        )
        VisualColorGroup(
            dynamicColor = dynamicColor,
            themeId = themeId,
            customThemes = customThemes,
            onDynamicColorToggle = onDynamicColorToggle,
            onThemeConfigClick = onThemeConfigClick,
            colorCatalog = colorCatalog,
        )
        VisualPersonalGroup(
            chatBackground = chatBackground,
            nodeBackground = nodeBackground,
            fontSize = fontSize,
            fontWeight = fontWeight,
            onBackgroundClick = onBackgroundClick,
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
            avatarSurge = true,
            messageAnimation = true,
            scrollBounce = false,
            onBack = {},
            onDynamicColorToggle = {},
            onAvatarSurgeToggle = {},
            onMessageAnimationToggle = {},
            onScrollBounceToggle = {},
            onThemeConfigClick = {},
            onFontSizeClick = {},
            onFontWeightClick = {},
        )
    }
}
