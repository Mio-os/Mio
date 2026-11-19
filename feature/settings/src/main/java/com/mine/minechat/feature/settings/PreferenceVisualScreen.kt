package com.mine.minechat.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.WheelSheet
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.CustomFontGroup
import com.mine.minechat.core.model.FontSettings
import com.mine.minechat.core.model.NavBarMode
import com.mine.minechat.core.model.SidebarMode
import com.mine.minechat.feature.settings.R
import com.mine.minechat.feature.settings.component.VisualEffectGroup
import com.mine.minechat.feature.settings.component.VisualFontGroup
import com.mine.minechat.feature.settings.component.VisualThemeGroup
import com.mine.minechat.feature.settings.component.fontWeightLabelRes
import org.koin.androidx.compose.koinViewModel

// 偏好·外观子页：主题 / 字体 / 动效 三个分区（分区气泡在 component/PreferenceVisualGroups.kt）
@Composable
fun PreferenceVisualScreen(
    viewModel: SettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onThemeConfigClick: () -> Unit = {},
    onFontConfigClick: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var showFontSizeSheet by remember { mutableStateOf(false) }
    var showFontWeightSheet by remember { mutableStateOf(false) }
    PreferenceVisualScreenContent(
        dynamicColor = uiState.dynamicColor,
        fontSize = uiState.fontSize,
        fontWeight = uiState.fontWeight,
        fontGroupId = uiState.fontGroupId,
        customFontGroups = uiState.customFontGroups,
        avatarSurge = uiState.avatarSurge,
        messageAnimation = uiState.messageAnimation,
        glassBlur = uiState.glassBlur,
        navBarMode = uiState.navBarMode,
        sidebarMode = uiState.sidebarMode,
        scrollBounce = uiState.scrollBounce,
        onBack = onBack,
        onDynamicColorToggle = viewModel::onDynamicColorToggle,
        onAvatarSurgeToggle = viewModel::onAvatarSurgeToggle,
        onMessageAnimationToggle = viewModel::onMessageAnimationToggle,
        onGlassBlurToggle = viewModel::onGlassBlurToggle,
        onNavBarModeSelect = viewModel::onNavBarModeSelect,
        onSidebarModeSelect = viewModel::onSidebarModeSelect,
        onScrollBounceToggle = viewModel::onScrollBounceToggle,
        onThemeConfigClick = onThemeConfigClick,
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

// 页面主体：骨架分发，三个分区气泡在 component/PreferenceVisualGroups.kt
@Composable
private fun PreferenceVisualScreenContent(
    dynamicColor: Boolean,
    fontSize: Int,
    fontWeight: Int,
    fontGroupId: String,
    customFontGroups: List<CustomFontGroup>,
    avatarSurge: Boolean,
    messageAnimation: Boolean,
    glassBlur: Boolean,
    navBarMode: NavBarMode,
    sidebarMode: SidebarMode,
    scrollBounce: Boolean,
    onBack: () -> Unit,
    onDynamicColorToggle: (Boolean) -> Unit,
    onAvatarSurgeToggle: (Boolean) -> Unit,
    onMessageAnimationToggle: (Boolean) -> Unit,
    onGlassBlurToggle: (Boolean) -> Unit,
    onNavBarModeSelect: (NavBarMode) -> Unit,
    onSidebarModeSelect: (SidebarMode) -> Unit,
    onScrollBounceToggle: (Boolean) -> Unit,
    onThemeConfigClick: () -> Unit,
    onFontConfigClick: () -> Unit,
    onFontSizeClick: () -> Unit,
    onFontWeightClick: () -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.settings_group_visual),
        onBack = onBack,
    ) {
        VisualThemeGroup(
            dynamicColor = dynamicColor,
            onDynamicColorToggle = onDynamicColorToggle,
            onThemeConfigClick = onThemeConfigClick,
        )
        VisualFontGroup(
            fontSize = fontSize,
            fontWeight = fontWeight,
            fontGroupId = fontGroupId,
            customFontGroups = customFontGroups,
            onFontConfigClick = onFontConfigClick,
            onFontSizeClick = onFontSizeClick,
            onFontWeightClick = onFontWeightClick,
        )
        VisualEffectGroup(
            avatarSurge = avatarSurge,
            messageAnimation = messageAnimation,
            glassBlur = glassBlur,
            navBarMode = navBarMode,
            sidebarMode = sidebarMode,
            scrollBounce = scrollBounce,
            onAvatarSurgeToggle = onAvatarSurgeToggle,
            onMessageAnimationToggle = onMessageAnimationToggle,
            onGlassBlurToggle = onGlassBlurToggle,
            onNavBarModeSelect = onNavBarModeSelect,
            onSidebarModeSelect = onSidebarModeSelect,
            onScrollBounceToggle = onScrollBounceToggle,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun PreferenceVisualScreenPreview() {
    MineChatTheme {
        PreferenceVisualScreenContent(
            dynamicColor = false,
            fontSize = 16,
            fontWeight = 400,
            fontGroupId = "serif",
            customFontGroups = emptyList(),
            avatarSurge = true,
            messageAnimation = true,
            glassBlur = false,
            navBarMode = NavBarMode.Normal,
            sidebarMode = SidebarMode.Overlay,
            scrollBounce = false,
            onBack = {},
            onDynamicColorToggle = {},
            onAvatarSurgeToggle = {},
            onMessageAnimationToggle = {},
            onGlassBlurToggle = {},
            onNavBarModeSelect = {},
            onSidebarModeSelect = {},
            onScrollBounceToggle = {},
            onThemeConfigClick = {},
            onFontConfigClick = {},
            onFontSizeClick = {},
            onFontWeightClick = {},
        )
    }
}
