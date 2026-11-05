package com.mine.minechat.feature.assistant.component

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.ValuePill
import com.mine.minechat.core.designsystem.component.WheelSheet
import com.mine.minechat.feature.assistant.R

// 上下文压缩的四项配置（助手级）；windowTokens = 触发线分母，modelReady = 压缩模型已配。
internal data class CompressSetting(
    val triggerPercent: Int,
    val keepPercent: Int,
    val ratio: Int,
    val windowTokens: Int,
    val modelReady: Boolean,
)

// 「上下文压缩」分区：方式 / 触发比例 / 保留比例 / 压缩比四项。
@Composable
internal fun CompressSection(
    compress: CompressSetting,
    onModeClick: () -> Unit,
    onTriggerClick: () -> Unit,
    onKeepClick: () -> Unit,
    onRatioClick: () -> Unit,
) {
    val auto = compress.triggerPercent > 0
    CardGroup(title = { Text(stringResource(R.string.assistant_compress_section)) }) {
        item(
            onClick = onModeClick,
            headlineContent = { Text(stringResource(R.string.assistant_compress_mode)) },
            trailingContent = {
                ValuePill(
                    text = stringResource(
                        if (auto) R.string.assistant_compress_mode_auto
                        else R.string.assistant_compress_mode_manual,
                    ),
                )
            },
        )
        item(
            onClick = onTriggerClick,
            headlineContent = { Text(stringResource(R.string.assistant_compress_threshold)) },
            trailingContent = { ValuePill(text = "${compress.triggerPercent}%") },
        )
        item(
            onClick = onKeepClick,
            headlineContent = { Text(stringResource(R.string.assistant_compress_keep)) },
            trailingContent = { ValuePill(text = "${compress.keepPercent}%") },
        )
        item(
            onClick = onRatioClick,
            headlineContent = { Text(stringResource(R.string.assistant_compress_ratio)) },
            trailingContent = { ValuePill(text = "${compress.ratio}") },
        )
    }
}

// 整数档位滚轮宿主（三项比例共用）：条目表与初始索引由调用方给。
@Composable
internal fun ChoiceWheelSheet(
    show: Boolean,
    title: String,
    entries: List<String>,
    initialIndex: Int,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    if (!show) return
    WheelSheet(
        title = title,
        entries = entries,
        initialIndex = initialIndex,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

// token 数 → 人读文字（96000 → 「96k」）；整数算术，不引 Locale。
internal fun tokenAmountText(tokens: Int): String {
    if (tokens < 1000) return tokens.toString()
    val tenths = tokens / 100
    val frac = tenths % 10
    return if (frac == 0) "${tenths / 10}k" else "${tenths / 10}.${frac}k"
}
