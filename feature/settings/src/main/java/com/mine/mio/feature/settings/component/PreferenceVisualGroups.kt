package com.mine.mio.feature.settings.component

import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.ValuePill
import com.mine.mio.core.designsystem.theme.PresetFontGroups
import com.mine.mio.core.model.ChatBackgroundSettings
import com.mine.mio.core.model.CustomFontGroup
import com.mine.mio.core.model.SurfacePackRecipe
import com.mine.mio.core.model.SurfacePackRecipes
import com.mine.mio.feature.settings.R

// 偏好·外观子页的分区气泡（仅本模块消费）：风格与材质 / 主题配色 / 字体 / 界面动效

// 风格与材质气泡：界面风格骨相（经典简洁 / 沉浸悬浮）+ 表面材质包（内置与自定义）
@Composable
internal fun VisualStyleGroup(
    styleKitId: String,
    surfacePackId: String,
    customSurfacePacks: List<SurfacePackRecipe>,
    onStyleKitSelect: (String) -> Unit,
    onSurfacePackClick: () -> Unit,
) {
    val activePack = SurfacePackRecipes.resolve(surfacePackId, customSurfacePacks)
    CardGroup(title = { Text(stringResource(R.string.settings_sub_style_surface)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.settings_item_layout_style_kit)) },
            supportingContent = { Text(stringResource(R.string.settings_item_layout_style_kit_desc)) },
            trailingContent = {
                StyleKitChip(currentId = styleKitId, onSelect = onStyleKitSelect)
            },
        )
        item(
            onClick = onSurfacePackClick,
            headlineContent = { Text(stringResource(R.string.settings_surface_pack_title)) },
            supportingContent = { Text(stringResource(R.string.settings_item_effect_surface_style_desc)) },
            trailingContent = {
                ValuePill(text = activePack.name)
            },
        )
    }
}

// 主题气泡：动态颜色开关 + 自定义主题入口
@Composable
internal fun VisualThemeGroup(
    dynamicColor: Boolean,
    onDynamicColorToggle: (Boolean) -> Unit,
    onThemeConfigClick: () -> Unit,
    chatBackground: ChatBackgroundSettings = ChatBackgroundSettings(),
    onBackgroundClick: () -> Unit = {},
) {
    val bgLabel = when {
        chatBackground.useGradientBackground -> stringResource(R.string.settings_background_mode_gradient)
        chatBackground.activeBackground.isNotBlank() -> stringResource(R.string.settings_background_mode_image)
        else -> stringResource(R.string.settings_background_mode_solid)
    }
    CardGroup(title = { Text(stringResource(R.string.settings_sub_theme)) }) {
        // Android 12+ (API 31) 才支持系统壁纸动态取色；旧系统隐藏开关，避免无效开关锁死主题选择
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            item(
                headlineContent = { Text(stringResource(R.string.settings_dynamic_color)) },
                supportingContent = { Text(stringResource(R.string.settings_dynamic_color_desc)) },
                trailingContent = { Switch(checked = dynamicColor, onCheckedChange = onDynamicColorToggle) },
            )
        }
        item(
            onClick = onThemeConfigClick,
            headlineContent = { Text(stringResource(R.string.settings_custom_theme)) },
            supportingContent = { Text(stringResource(R.string.settings_custom_theme_desc)) },
        )
        item(
            onClick = onBackgroundClick,
            headlineContent = { Text(stringResource(R.string.settings_item_background)) },
            supportingContent = { Text(stringResource(R.string.settings_item_background_desc)) },
            trailingContent = { ValuePill(text = bgLabel) },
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

// 动效气泡：头像涌动 + 过渡动画 + 滚动回弹（页面材质与侧边栏模式已移至「布局」页）
@Composable
internal fun VisualEffectGroup(
    avatarSurge: Boolean,
    messageAnimation: Boolean,
    scrollBounce: Boolean,
    onAvatarSurgeToggle: (Boolean) -> Unit,
    onMessageAnimationToggle: (Boolean) -> Unit,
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
        // 滚动回弹：关（默认）= 硬边界；开 = 弹性回弹
        item(
            headlineContent = { Text(stringResource(R.string.settings_item_effect_scroll_bounce)) },
            supportingContent = { Text(stringResource(R.string.settings_item_effect_scroll_bounce_desc)) },
            trailingContent = { Switch(checked = scrollBounce, onCheckedChange = onScrollBounceToggle) },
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
