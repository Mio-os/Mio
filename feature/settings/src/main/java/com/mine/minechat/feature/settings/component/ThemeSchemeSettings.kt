package com.mine.minechat.feature.settings.component

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.SegmentedChoiceRow
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ThemeColorMode
import com.mine.minechat.core.model.ThemeSpec
import com.mine.minechat.core.model.availableSpecs
import com.mine.minechat.feature.settings.R

// 创建页「配色方案」弹窗私有尺寸（集中声明，构建代码里不写死具体值）
private val SectionGap = 16.dp

// 对比度五档（-1.0 ~ +1.0，0=标准），标签直接显示数值
private val ContrastLevels = listOf(-1.0, -0.5, 0.0, 0.5, 1.0)

/**
 * 右上角设置入口：一颗齿轮按钮（同设置页「偏好设置」左侧图标），点击居中弹「配色方案」弹窗；
 * 三种色数一律渲染——规范段仅一色（Spec2021/Spec2025）与两色（融合/spec2026）有，
 * 三色只有对比度段；对比度五档三色数通用。
 */
@Composable
internal fun ThemeSchemeSettings(
    colorMode: ThemeColorMode,
    spec: ThemeSpec,
    contrastLevel: Double,
    onSpecChange: (ThemeSpec) -> Unit,
    onContrastChange: (Double) -> Unit,
) {
    var showDialog by remember { mutableStateOf(false) }
    IconButton(onClick = { showDialog = true }) {
        Icon(
            imageVector = AppIcons.Settings_Preference,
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

/**
 * 配色方案弹窗（外观同「新建提供商」弹窗家族：无打勾、当前项高亮）：
 * 规范段 + 对比度段纵向排列，点选即生效**不关闭**弹窗（创建页预览实时重生成），关闭按钮/点外部退出。
 */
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
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_theme_spec_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(SectionGap)) {
                if (options.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.settings_theme_spec),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.settings_theme_dialog_close))
            }
        },
    )
}

/** 对比度数值标签：-1 / -0.5 / 0 / +0.5 / +1（正数带 + 号，整值去小数尾）。 */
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
    MineChatTheme {
        ThemeSchemeSettings(
            colorMode = ThemeColorMode.One,
            spec = ThemeSpec.Spec2021,
            contrastLevel = 0.0,
            onSpecChange = {},
            onContrastChange = {},
        )
    }
}
