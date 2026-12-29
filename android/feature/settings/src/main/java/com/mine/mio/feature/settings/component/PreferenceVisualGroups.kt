package com.mine.mio.feature.settings.component

import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.MioSwitch
import com.mine.mio.core.designsystem.component.ValuePill
import com.mine.mio.core.designsystem.theme.ColorCatalogFacade
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.model.ChatBackgroundSettings
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.NodeBackground
import com.mine.mio.feature.settings.R

// 偏好·外观子页的外置共用分区（主题配色 / 背景与阅读排版 / 动效）：
// UI 风格与声明式风格微调见同包 VisualStyleSection.kt。

@Composable
internal fun VisualColorGroup(
    dynamicColor: Boolean,
    themeId: String,
    customThemes: List<CustomTheme>,
    onDynamicColorToggle: (Boolean) -> Unit,
    onThemeConfigClick: () -> Unit,
    colorCatalog: ColorCatalogFacade? = null,
) {
    val catalog = rememberSettingsColorCatalog(colorCatalog)
    val activeCustom = customThemes.firstOrNull { it.id == themeId }
    val activePreset = catalog?.findPreset(themeId)
    val activeColorPolicy = LocalMioStyleKit.current.colorPolicy
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        ColorPolicyNoticeBanner(policy = activeColorPolicy)
        CardGroup(title = { Text(stringResource(R.string.settings_sub_color_system)) }) {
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
                        activePreset != null -> Text(stringResource(activePreset.nameResId))
                    }
                },
            )
        }
    }
}

// 1 包 1 字体：字体由当前 UI 风格包统一决定，外观页仅保留聊天背景与个人阅读字号/字重调节。
@Composable
internal fun VisualPersonalGroup(
    chatBackground: ChatBackgroundSettings,
    nodeBackground: NodeBackground = NodeBackground(),
    fontSize: Int,
    fontWeight: Int,
    onBackgroundClick: () -> Unit,
    onFontSizeClick: () -> Unit,
    onFontWeightClick: () -> Unit,
) {
    val bgLabel = if (chatBackground.followNodeBackground) {
        when {
            nodeBackground.mode == NodeBackground.MODE_GRADIENT ->
                stringResource(R.string.settings_background_mode_gradient)
            nodeBackground.mode == NodeBackground.MODE_IMAGE &&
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
            headlineContent = { Text(stringResource(R.string.settings_font_pack_unified_title)) },
            supportingContent = { Text(stringResource(R.string.settings_font_pack_unified_desc)) },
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
