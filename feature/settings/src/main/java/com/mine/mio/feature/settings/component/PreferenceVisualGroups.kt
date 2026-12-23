package com.mine.mio.feature.settings.component

import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.ValuePill
import com.mine.mio.core.designsystem.theme.PresetFontGroups
import com.mine.mio.core.designsystem.theme.PresetThemes
import com.mine.mio.core.model.ChatBackgroundSettings
import com.mine.mio.core.model.CustomFontGroup
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.feature.settings.R
import com.mine.mio.core.designsystem.component.MioSwitch

// 偏好·外观子页的外置共用分区（第 3 层色彩系统 / 第 4 层背景与字体 / 动效）：
// 第 1 层明暗与第 2 层 UI 风格见同包 VisualStyleSection.kt。

// 第 3 层：外置主题配色（跨所有 UI 风格共用：动态颜色 + 配色方案入口）
@Composable
internal fun VisualColorGroup(
    dynamicColor: Boolean,
    themeId: String,
    customThemes: List<CustomTheme>,
    onDynamicColorToggle: (Boolean) -> Unit,
    onThemeConfigClick: () -> Unit,
) {
    val activeCustom = customThemes.firstOrNull { it.id == themeId }
    val activePreset = PresetThemes.firstOrNull { it.id == themeId }
    CardGroup(title = { Text(stringResource(R.string.settings_sub_color_system)) }) {
        // Android 12+ (API 31) 才支持系统壁纸动态取色；旧系统隐藏开关，避免无效开关锁死主题选择
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            item(
                headlineContent = { Text(stringResource(R.string.settings_dynamic_color)) },
                supportingContent = { Text(stringResource(R.string.settings_dynamic_color_desc)) },
                trailingContent = { MioSwitch(checked = dynamicColor, onCheckedChange = onDynamicColorToggle) },
            )
        }
        item(
            onClick = onThemeConfigClick,
            headlineContent = { Text(stringResource(R.string.settings_custom_theme)) },
            supportingContent = { Text(stringResource(R.string.settings_custom_theme_desc)) },
            trailingContent = {
                when {
                    dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                        ValuePill(text = stringResource(R.string.settings_dynamic_color))
                    activeCustom != null ->
                        ValuePill(text = activeCustom.name.ifBlank { stringResource(R.string.settings_unnamed_theme) })
                    activePreset != null -> activePreset.name()
                }
            },
        )
    }
}

// 第 4 层：外置个人画布与阅读习惯（跨所有风格和配色共用：聊天背景 + 字体排版）
@Composable
internal fun VisualPersonalGroup(
    chatBackground: ChatBackgroundSettings,
    nodeBackground: com.mine.mio.core.model.NodeBackground = com.mine.mio.core.model.NodeBackground(),
    fontSize: Int,
    fontWeight: Int,
    fontGroupId: String,
    customFontGroups: List<CustomFontGroup>,
    onBackgroundClick: () -> Unit,
    onFontConfigClick: () -> Unit,
    onFontSizeClick: () -> Unit,
    onFontWeightClick: () -> Unit,
) {
    val bgLabel = if (chatBackground.followNodeBackground) {
        when {
            nodeBackground.mode == com.mine.mio.core.model.NodeBackground.MODE_GRADIENT ->
                stringResource(R.string.settings_background_mode_gradient)
            nodeBackground.mode == com.mine.mio.core.model.NodeBackground.MODE_IMAGE &&
                (nodeBackground.hasLandscape || nodeBackground.hasPortrait) ->
                stringResource(R.string.settings_background_mode_image)
            else -> stringResource(R.string.settings_background_mode_solid)
        }
    } else {
        when {
            chatBackground.useGradientBackground -> stringResource(R.string.settings_background_mode_gradient)
            chatBackground.activeBackground.isNotBlank() -> stringResource(R.string.settings_background_mode_image)
            else -> stringResource(R.string.settings_background_mode_solid)
        }
    }
    CardGroup(title = { Text(stringResource(R.string.settings_sub_personal_canvas)) }) {
        item(
            onClick = onBackgroundClick,
            headlineContent = { Text(stringResource(R.string.settings_item_background)) },
            supportingContent = { Text(stringResource(R.string.settings_item_background_desc)) },
            trailingContent = { ValuePill(text = bgLabel) },
        )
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

// 动效气泡：头像涌动 + 过渡动画 + 滚动回弹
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
            trailingContent = { MioSwitch(checked = avatarSurge, onCheckedChange = onAvatarSurgeToggle) },
        )
        item(
            headlineContent = { Text(stringResource(R.string.settings_item_effect_animation)) },
            supportingContent = { Text(stringResource(R.string.settings_item_effect_animation_desc)) },
            trailingContent = { MioSwitch(checked = messageAnimation, onCheckedChange = onMessageAnimationToggle) },
        )
        item(
            headlineContent = { Text(stringResource(R.string.settings_item_effect_scroll_bounce)) },
            supportingContent = { Text(stringResource(R.string.settings_item_effect_scroll_bounce_desc)) },
            trailingContent = { MioSwitch(checked = scrollBounce, onCheckedChange = onScrollBounceToggle) },
        )
    }
}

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
