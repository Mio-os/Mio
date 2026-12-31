package com.mine.mio.feature.settings

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.ValuePill
import com.mine.mio.core.designsystem.component.WheelSheet
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.FontSettings
import com.mine.mio.feature.settings.component.fontWeightLabelRes
import org.koin.androidx.compose.koinViewModel

// 阅读排版配置页（1 包 1 字体收口）：字体由当前 UI 风格包统一决定，仅保留个人阅读字号与字重调节。
@Composable
fun SettingsFontConfigScreen(
    viewModel: SettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var showFontSizeSheet by remember { mutableStateOf(false) }
    var showFontWeightSheet by remember { mutableStateOf(false) }

    SettingsFontConfigScreenContent(
        fontSize = uiState.fontSize,
        fontWeight = uiState.fontWeight,
        onBack = onBack,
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
private fun SettingsFontConfigScreenContent(
    fontSize: Int,
    fontWeight: Int,
    onBack: () -> Unit,
    onFontSizeClick: () -> Unit,
    onFontWeightClick: () -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.settings_sub_font),
        onBack = onBack,
    ) {
        CardGroup {
            item(
                headlineContent = { Text(stringResource(R.string.settings_font_pack_unified_title)) },
                supportingContent = { Text(stringResource(R.string.settings_font_pack_unified_desc)) },
            )
            item(
                onClick = onFontSizeClick,
                headlineContent = { Text(stringResource(R.string.settings_item_font_size)) },
                supportingContent = { Text(stringResource(R.string.settings_item_font_size_desc)) },
                trailingContent = { ValuePill(text = fontSize.toString()) },
            )
            item(
                onClick = onFontWeightClick,
                headlineContent = { Text(stringResource(R.string.settings_item_font_weight)) },
                supportingContent = { Text(stringResource(R.string.settings_item_font_weight_desc)) },
                trailingContent = { ValuePill(text = stringResource(fontWeightLabelRes(fontWeight))) },
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsFontConfigScreenPreview() {
    MioTheme {
        SettingsFontConfigScreenContent(
            fontSize = FontSettings.DEFAULT_FONT_SIZE,
            fontWeight = FontSettings.DEFAULT_FONT_WEIGHT,
            onBack = {},
            onFontSizeClick = {},
            onFontWeightClick = {},
        )
    }
}
