package com.mine.mio.feature.settings.component

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.SegmentedChoiceRow
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ThemeColorMode
import com.mine.mio.core.model.ThemeSpec
import com.mine.mio.core.model.availableSpecs
import com.mine.mio.feature.settings.R
import com.mine.mio.core.designsystem.component.MioAlertDialog

// 创建页「配色方案」弹窗私有尺寸（集中声明）
private val SectionGap = 16.dp

// 对比度五档（-1.0 ~ +1.0，0=标准），标签直接显示数值
private val ContrastLevels = listOf(-1.0, -0.5, 0.0, 0.5, 1.0)

// 右上角设置入口：齿轮按钮，点击弹「配色方案」弹窗（规范段按色数显示，对比度三色数通用）
@Composable
internal fun ThemeSchemeSettings(
    colorMode: ThemeColorMode,
    spec: ThemeSpec,
    contrastLevel: Double,
    onSpecChange: (ThemeSpec) -> Unit,
    onContrastChange: (Double) -> Unit,
) {
    var showDialog by remember { mutableStateOf(false) }
    MioIconButton(onClick = { showDialog = true }) {
        Icon(
            imageVector = LocalMioIconPack.current.resolve(MioIconKey.HomeSettings),
            contentDescription = stringResource(R.string.settings_theme_spec_dialog_title),
        )
    }
    if (showDialog) {
        ThemeSchemeSettingsDialog(
            colorMode = colorMode,
            spec = spec,
            contrastLevel = contrastLevel,
            onSpecChange = onSpecChange,
            onContrastChange = onContrastChange,
            onDismiss = { showDialog = false },
        )
    }
}

// 配色方案弹窗：规范段 + 对比度段，点选即生效不关闭（预览实时重生成）
@Composable
private fun ThemeSchemeSettingsDialog(
    colorMode: ThemeColorMode,
    spec: ThemeSpec,
    contrastLevel: Double,
    onSpecChange: (ThemeSpec) -> Unit,
    onContrastChange: (Double) -> Unit,
    onDismiss: () -> Unit,
) {
    val options = colorMode.availableSpecs
    MioAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_theme_spec_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(SectionGap)) {
                if (options.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.settings_theme_spec),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.textColors.secondary,
                    )
                    SegmentedChoiceRow(
                        options = options,
                        selected = spec,
                        onSelect = onSpecChange,
                        label = { stringResource(specLabel(it)) },
                    )
                }
                Text(
                    text = stringResource(R.string.settings_theme_contrast),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.textColors.secondary,
                )
                SegmentedChoiceRow(
                    options = ContrastLevels,
                    selected = contrastLevel,
                    onSelect = onContrastChange,
                    label = { formatContrastLevel(it) },
                )
            }
        },
        confirmButton = {},
        dismissButton = {
            MioTextButton(onClick = onDismiss) {
                Text(stringResource(R.string.settings_theme_dialog_close))
            }
        },
    )
}

// 对比度数值标签：正数带 + 号，整值去小数尾
private fun formatContrastLevel(value: Double): String {
    val text = if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
    return if (value > 0) "+$text" else text
}

@StringRes
private fun specLabel(spec: ThemeSpec): Int = when (spec) {
    ThemeSpec.Spec2021 -> R.string.settings_theme_spec_2021
    ThemeSpec.Spec2025 -> R.string.settings_theme_spec_2025
    ThemeSpec.Fusion -> R.string.settings_theme_spec_fusion
    ThemeSpec.Spec2026 -> R.string.settings_theme_spec_2026
}

@Preview(showBackground = true)
@Composable
private fun ThemeSchemeSettingsPreview() {
    MioTheme {
        ThemeSchemeSettings(
            colorMode = ThemeColorMode.One,
            spec = ThemeSpec.Spec2021,
            contrastLevel = 0.0,
            onSpecChange = {},
            onContrastChange = {},
        )
    }
}
