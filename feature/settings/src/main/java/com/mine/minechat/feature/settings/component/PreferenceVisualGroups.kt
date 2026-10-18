package com.mine.minechat.feature.settings.component

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.theme.PresetFontGroups
import com.mine.minechat.core.model.CustomFontGroup
import com.mine.minechat.core.model.SidebarMode
import com.mine.minechat.feature.settings.R

// 字号/字体组「值胶囊」尺寸（私有集中，§7.7）
private val FontValuePillHeight = 32.dp
private val FontValuePillHorizontalPadding = 12.dp

/**
 * 偏好·外观子页的三个分区气泡（2026-09-26 ④ A批拆包自 PreferenceVisualScreen.kt——
 * 提取子件后原文件撞 300 有效行文件闸，随拆随挪进 component/，同主题页/字体页分区子件一个刀路）。
 * internal：仅本模块的 PreferenceVisualScreenContent 消费。
 */

/** 主题气泡：动态颜色开关（自动取色，接真实状态）+ 自定义主题入口（动态颜色在上，右侧无箭头）。 */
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

/** 字体气泡：字体家族（值胶囊显示组名）+ 字体大小（值胶囊显示字号）+ 字体粗细（值胶囊显示中文叫法）。 */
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

/**
 * 动效气泡：头像涌动（接 chat 流式头像形状）+ 过渡动画（接输入区胶囊描边动效）+ 毛玻璃效果（全局一闸，接 chat Haze）
 * + 侧边栏模式（覆盖/挤压滑动胶囊，接 chat 抽屉变换）。
 */
@Composable
internal fun VisualEffectGroup(
    avatarSurge: Boolean,
    messageAnimation: Boolean,
    glassBlur: Boolean,
    sidebarMode: SidebarMode,
    onAvatarSurgeToggle: (Boolean) -> Unit,
    onMessageAnimationToggle: (Boolean) -> Unit,
    onGlassBlurToggle: (Boolean) -> Unit,
    onSidebarModeSelect: (SidebarMode) -> Unit,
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
        item(
            headlineContent = { Text(stringResource(R.string.settings_item_effect_sidebar_mode)) },
            supportingContent = { Text(stringResource(R.string.settings_item_effect_sidebar_mode_desc)) },
            trailingContent = { SidebarModeChip(current = sidebarMode, onSelect = onSidebarModeSelect) },
        )
    }
}

/** 当前选中字体组的展示名：预设 → 预设名；自定义 → 组名（空则「未命名字体」）；兜底 → 系统默认。 */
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

/** 字重档位 → 中文叫法字符串资源 id（顺序与 FontSettings.FONT_WEIGHTS 一一对应）。
 * internal：主页滚轮弹窗（WheelSheet entries）也要用。 */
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

/** 「值胶囊」：固定高 32dp、宽随内容、左右 12dp 内边距的全圆角小气泡。 */
@Composable
private fun ValuePill(text: String) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .height(FontValuePillHeight)
            .clip(RoundedCornerShape(percent = 50))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = FontValuePillHorizontalPadding),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
    }
}
