package com.mine.minechat.feature.settings.component

import androidx.annotation.StringRes
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.ValuePill
import com.mine.minechat.core.designsystem.theme.PresetFontGroups
import com.mine.minechat.core.model.CustomFontGroup
import com.mine.minechat.core.model.NavBarMode
import com.mine.minechat.core.model.SidebarMode
import com.mine.minechat.feature.settings.R

// 偏好·外观子页的三个分区气泡（仅本模块消费）

// 主题气泡：动态颜色开关 + 自定义主题入口
@Composable
internal fun VisualThemeGroup(
    dynamicColor: Boolean,
    onDynamicColorToggle: (Boolean) -> Unit,
    onThemeConfigClick: () -> Unit,
) {
    CardGroup(title = { Text(stringResource(R.string.settings_sub_theme)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.settings_dynamic_color)) },
            supportingContent = { Text(stringResource(R.string.settings_dynamic_color_desc)) },
            trailingContent = { Switch(checked = dynamicColor, onCheckedChange = onDynamicColorToggle) },
        )
        item(
            onClick = onThemeConfigClick,
            headlineContent = { Text(stringResource(R.string.settings_custom_theme)) },
            supportingContent = { Text(stringResource(R.string.settings_custom_theme_desc)) },
        )
    }
}

// 字体气泡：字体家族 + 字体大小 + 字体粗细（尾部值胶囊显示当前值）
@Composable
internal fun VisualFontGroup(
    fontSize: Int,
    fontWeight: Int,
    fontGroupId: String,
    customFontGroups: List<CustomFontGroup>,
    onFontConfigClick: () -> Unit,
    onFontSizeClick: () -> Unit,
    onFontWeightClick: () -> Unit,
) {
    CardGroup(title = { Text(stringResource(R.string.settings_sub_font)) }) {
        item(
            onClick = onFontConfigClick,
            headlineContent = { Text(stringResource(R.string.settings_item_font_family)) },
            supportingContent = { Text(stringResource(R.string.settings_item_font_family_desc)) },
            trailingContent = {
                ValuePill(text = fontGroupDisplayName(fontGroupId, customFontGroups))
            },
        )
        item(
            onClick = onFontSizeClick,
            headlineContent = { Text(stringResource(R.string.settings_item_font_size)) },
            supportingContent = { Text(stringResource(R.string.settings_item_font_size_desc)) },
            trailingContent = {
                ValuePill(text = fontSize.toString())
            },
        )
        item(
            onClick = onFontWeightClick,
            headlineContent = { Text(stringResource(R.string.settings_item_font_weight)) },
            supportingContent = { Text(stringResource(R.string.settings_item_font_weight_desc)) },
            trailingContent = {
                ValuePill(text = stringResource(fontWeightLabelRes(fontWeight)))
            },
        )
    }
}

// 动效气泡：头像涌动 + 过渡动画 + 毛玻璃 + 滚动回弹 + 侧边栏模式
@Composable
internal fun VisualEffectGroup(
    avatarSurge: Boolean,
    messageAnimation: Boolean,
    glassBlur: Boolean,
    navBarMode: NavBarMode,
    sidebarMode: SidebarMode,
    scrollBounce: Boolean,
    onAvatarSurgeToggle: (Boolean) -> Unit,
    onMessageAnimationToggle: (Boolean) -> Unit,
    onGlassBlurToggle: (Boolean) -> Unit,
    onNavBarModeSelect: (NavBarMode) -> Unit,
    onSidebarModeSelect: (SidebarMode) -> Unit,
    onScrollBounceToggle: (Boolean) -> Unit,
) {
    CardGroup(title = { Text(stringResource(R.string.settings_sub_effect)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.settings_item_effect_avatar_surge)) },
            supportingContent = { Text(stringResource(R.string.settings_item_effect_avatar_surge_desc)) },
            trailingContent = { Switch(checked = avatarSurge, onCheckedChange = onAvatarSurgeToggle) },
        )
        item(
            headlineContent = { Text(stringResource(R.string.settings_item_effect_animation)) },
            supportingContent = { Text(stringResource(R.string.settings_item_effect_animation_desc)) },
            trailingContent = { Switch(checked = messageAnimation, onCheckedChange = onMessageAnimationToggle) },
        )
        item(
            headlineContent = { Text(stringResource(R.string.settings_item_effect_glass)) },
            supportingContent = { Text(stringResource(R.string.settings_item_effect_glass_desc)) },
            trailingContent = { Switch(checked = glassBlur, onCheckedChange = onGlassBlurToggle) },
        )
        // 滚动回弹：关（默认）= 硬边界；开 = 弹性回弹
        item(
            headlineContent = { Text(stringResource(R.string.settings_item_effect_scroll_bounce)) },
            supportingContent = { Text(stringResource(R.string.settings_item_effect_scroll_bounce_desc)) },
            trailingContent = { Switch(checked = scrollBounce, onCheckedChange = onScrollBounceToggle) },
        )
        item(
            headlineContent = { Text(stringResource(R.string.settings_item_effect_nav_bar_mode)) },
            supportingContent = { Text(stringResource(R.string.settings_item_effect_nav_bar_mode_desc)) },
            trailingContent = { NavBarModeChip(current = navBarMode, onSelect = onNavBarModeSelect) },
        )
        item(
            headlineContent = { Text(stringResource(R.string.settings_item_effect_sidebar_mode)) },
            supportingContent = { Text(stringResource(R.string.settings_item_effect_sidebar_mode_desc)) },
            trailingContent = { SidebarModeChip(current = sidebarMode, onSelect = onSidebarModeSelect) },
        )
    }
}

// 当前选中字体组的展示名（预设名 / 组名 / 兜底系统默认）
@Composable
private fun fontGroupDisplayName(
    fontGroupId: String,
    customFontGroups: List<CustomFontGroup>,
): String {
    PresetFontGroups.firstOrNull { it.id == fontGroupId }
        ?.let { return stringResource(it.nameRes) }
    val custom = customFontGroups.firstOrNull { it.id == fontGroupId }
    return if (custom == null) {
        stringResource(PresetFontGroups.first().nameRes)
    } else {
        custom.name.ifBlank { stringResource(R.string.settings_unnamed_font) }
    }
}

// 字重档位 → 中文叫法字符串资源 id（顺序与 FontSettings.FONT_WEIGHTS 对应；主页滚轮弹窗也用）
@StringRes
internal fun fontWeightLabelRes(weight: Int): Int = when (weight) {
    100 -> R.string.font_weight_thin
    200 -> R.string.font_weight_extra_light
    300 -> R.string.font_weight_light
    400 -> R.string.font_weight_normal
    500 -> R.string.font_weight_medium
    600 -> R.string.font_weight_semibold
    700 -> R.string.font_weight_bold
    800 -> R.string.font_weight_extra_bold
    900 -> R.string.font_weight_black
    else -> R.string.font_weight_normal
}

// 「值胶囊」：公共件 ValuePill
