package com.mine.minechat.feature.settings.component

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.ThemeVariant
import com.mine.minechat.feature.settings.R

// 「配色风格」弹窗列表行私有尺寸（集中声明）
private val VariantRowCorner = 12.dp
private val VariantRowPaddingH = 16.dp
private val VariantRowPaddingV = 12.dp
private val VariantRowGap = 4.dp
private val VariantListMaxHeight = 400.dp

// 风格方案入口（仅一色模式渲染）：调色板按钮，点击弹「配色风格」弹窗选 Variant
@Composable
internal fun ThemeVariantSelector(
    variant: ThemeVariant,
    onVariantChange: (ThemeVariant) -> Unit,
) {
    var showDialog by remember { mutableStateOf(false) }
    IconButton(onClick = { showDialog = true }) {
        Icon(
            imageVector = AppIcons.Settings_Theme,
            contentDescription = stringResource(R.string.settings_theme_variant_dialog_title),
        )
    }
    if (showDialog) {
        ThemeVariantDialog(
            variant = variant,
            onVariantSelect = {
                onVariantChange(it)
                showDialog = false
            },
            onDismiss = { showDialog = false },
        )
    }
}

// 配色风格弹窗：Variant 纵向高亮列表（超高滚动），点选即生效并关闭
@Composable
private fun ThemeVariantDialog(
    variant: ThemeVariant,
    onVariantSelect: (ThemeVariant) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_theme_variant_dialog_title)) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = VariantListMaxHeight)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(VariantRowGap),
            ) {
                ThemeVariant.entries.forEach { option ->
                    VariantRow(
                        variant = option,
                        selected = option == variant,
                        onSelect = onVariantSelect,
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.settings_theme_dialog_close))
            }
        },
    )
}

// 单行风格选项：选中高亮底，未选透明底
@Composable
private fun VariantRow(
    variant: ThemeVariant,
    selected: Boolean,
    onSelect: (ThemeVariant) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(VariantRowCorner))
            .background(if (selected) scheme.secondaryContainer else Color.Transparent)
            .clickable { onSelect(variant) }
            .padding(horizontal = VariantRowPaddingH, vertical = VariantRowPaddingV),
    ) {
        Text(
            text = stringResource(variantLabel(variant)),
            style = MaterialTheme.typography.bodyLarge,
            color = if (selected) scheme.onSecondaryContainer else MaterialTheme.textColors.primary,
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
    MineChatTheme {
        ThemeVariantSelector(
            variant = ThemeVariant.TonalSpot,
            onVariantChange = {},
        )
    }
}
