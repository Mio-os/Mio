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
import com.mine.minechat.core.model.SidebarMode
import com.mine.minechat.feature.settings.R
import com.mine.minechat.feature.settings.component.VisualEffectGroup
import com.mine.minechat.feature.settings.component.VisualFontGroup
import com.mine.minechat.feature.settings.component.VisualThemeGroup
import com.mine.minechat.feature.settings.component.fontWeightLabelRes
import org.koin.androidx.compose.koinViewModel

/**
 * 偏好·外观子页：主题 / 字体 / 动效 三个分区。
 * 主题 = 动态颜色（自动取色，接真实状态）+ 自定义主题；
 * 动效 = 头像涌动（接流式消息头像形状）+ 过渡动画（接输入区胶囊描边动效）+ 毛玻璃效果（全局一闸，接 chat 的 Haze）
 * + 侧边栏模式（覆盖/挤压二选一滑动胶囊，接 chat 抽屉变换）；
 * 字体 = 字体家族（右侧值胶囊显示当前选中组名）+ 字体大小（值胶囊显示字号、滚轮选）+ 字体粗细（值胶囊显示中文叫法）。
 * ⚠ 字体分区整组仅落盘、未接线到消息渲染（接线前调节无效果）。
 *
 * ④ A批拆包：三个分区气泡 + 值胶囊等实现件挪 `component/PreferenceVisualGroups.kt`
 * （提取后本文件撞 300 有效行文件闸），本页只留 Screen 接线、字号/字重滚轮弹窗与骨架分发。
 */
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
        sidebarMode = uiState.sidebarMode,
        scrollBounce = uiState.scrollBounce,
        onBack = onBack,
        onDynamicColorToggle = viewModel::onDynamicColorToggle,
        onAvatarSurgeToggle = viewModel::onAvatarSurgeToggle,
        onMessageAnimationToggle = viewModel::onMessageAnimationToggle,
        onGlassBlurToggle = viewModel::onGlassBlurToggle,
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

/** 页面主体：只留骨架分发，主题/字体/特效三个分区气泡在 `component/PreferenceVisualGroups.kt`。 */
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
    sidebarMode: SidebarMode,
    scrollBounce: Boolean,
    onBack: () -> Unit,
    onDynamicColorToggle: (Boolean) -> Unit,
    onAvatarSurgeToggle: (Boolean) -> Unit,
    onMessageAnimationToggle: (Boolean) -> Unit,
    onGlassBlurToggle: (Boolean) -> Unit,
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
            sidebarMode = sidebarMode,
            scrollBounce = scrollBounce,
            onAvatarSurgeToggle = onAvatarSurgeToggle,
            onMessageAnimationToggle = onMessageAnimationToggle,
            onGlassBlurToggle = onGlassBlurToggle,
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
            sidebarMode = SidebarMode.Overlay,
            scrollBounce = false,
            onBack = {},
            onDynamicColorToggle = {},
            onAvatarSurgeToggle = {},
            onMessageAnimationToggle = {},
            onGlassBlurToggle = {},
            onSidebarModeSelect = {},
            onScrollBounceToggle = {},
            onThemeConfigClick = {},
            onFontConfigClick = {},
            onFontSizeClick = {},
            onFontWeightClick = {},
        )
    }
}
