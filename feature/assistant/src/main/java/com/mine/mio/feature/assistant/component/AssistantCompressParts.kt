package com.mine.mio.feature.assistant.component

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.ValuePill
import com.mine.mio.core.designsystem.component.WheelSheet
import com.mine.mio.feature.assistant.R

// 上下文压缩的配置项（助手级）；windowTokens = 触发线分母，precompact = 预压缩/触顶压缩。
internal data class CompressSetting(
    val precompact: Boolean,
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
    val triggerPercent = com.mine.mio.core.model.effectiveCompressTriggerPercent(compress.triggerPercent)
    CardGroup(title = { Text(stringResource(R.string.assistant_compress_section)) }) {
        item(
            onClick = onModeClick,
            headlineContent = { Text(stringResource(R.string.assistant_compress_mode)) },
            trailingContent = {
                ValuePill(
                    text = stringResource(
                        if (compress.precompact) R.string.assistant_compress_mode_precompact
                        else R.string.assistant_compress_mode_threshold,
                    ),
                )
            },
        )
        item(
            onClick = onTriggerClick,
            headlineContent = { Text(stringResource(R.string.assistant_compress_threshold)) },
            trailingContent = { ValuePill(text = "$triggerPercent%") },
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
