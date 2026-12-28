package com.mine.mio.feature.settings.component

import androidx.annotation.StringRes
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.OptionPickerItem
import com.mine.mio.core.designsystem.component.SingleOptionPickerDialog
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ThemeVariant
import com.mine.mio.feature.settings.R

// 风格方案入口（仅一色模式渲染）：调色板按钮，点击弹「配色风格」公共单选弹窗选 Variant
@Composable
internal fun ThemeVariantSelector(
    variant: ThemeVariant,
    onVariantChange: (ThemeVariant) -> Unit,
) {
    var showDialog by remember { mutableStateOf(false) }
    MioIconButton(onClick = { showDialog = true }) {
        Icon(
            imageVector = LocalMioIconPack.current.resolve(MioIconKey.Theme),
            contentDescription = stringResource(R.string.settings_theme_variant_dialog_title),
        )
    }
    if (showDialog) {
        val options = ThemeVariant.entries.map { option ->
            OptionPickerItem(id = option.name, label = stringResource(variantLabel(option)))
        }
        SingleOptionPickerDialog(
            title = stringResource(R.string.settings_theme_variant_dialog_title),
            options = options,
            selectedId = variant.name,
            onSelect = { id ->
                ThemeVariant.entries.firstOrNull { it.name == id }?.let(onVariantChange)
            },
            onDismiss = { showDialog = false },
        )
    }
}

@StringRes
private fun variantLabel(variant: ThemeVariant): Int = when (variant) {
    ThemeVariant.TonalSpot -> R.string.settings_theme_variant_tonal_spot
    ThemeVariant.Vibrant -> R.string.settings_theme_variant_vibrant
    ThemeVariant.Expressive -> R.string.settings_theme_variant_expressive
    ThemeVariant.FruitSalad -> R.string.settings_theme_variant_fruit_salad
    ThemeVariant.Rainbow -> R.string.settings_theme_variant_rainbow
    ThemeVariant.Monochrome -> R.string.settings_theme_variant_monochrome
    ThemeVariant.Neutral -> R.string.settings_theme_variant_neutral
    ThemeVariant.Fidelity -> R.string.settings_theme_variant_fidelity
    ThemeVariant.Content -> R.string.settings_theme_variant_content
}

@Preview(showBackground = true)
@Composable
private fun ThemeVariantSelectorPreview() {
    MioTheme {
        ThemeVariantSelector(
            variant = ThemeVariant.TonalSpot,
            onVariantChange = {},
        )
    }
}
