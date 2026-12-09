package com.mine.mio.feature.assistant.component

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.CompressWheels
import com.mine.mio.core.designsystem.component.ValuePill
import com.mine.mio.core.designsystem.component.WheelSheet
import com.mine.mio.feature.assistant.R

// 上下文压缩的配置项（助手级）；windowTokens = 触发线分母，precompactPercent = 后台预压缩比例，triggerPercent = 触顶压缩比例。
internal data class CompressSetting(
    val precompactPercent: Int,
    val triggerPercent: Int,
    val keepPercent: Int,
    val ratio: Int,
    val windowTokens: Int,
    val modelReady: Boolean,
)

// 「上下文压缩」分区：预压缩 / 触顶 / 保留 / 压缩比四项。
@Composable
internal fun CompressSection(
    compress: CompressSetting,
    onPrecompactClick: () -> Unit,
    onTriggerClick: () -> Unit,
    onKeepClick: () -> Unit,
    onRatioClick: () -> Unit,
) {
    val offLabel = stringResource(R.string.assistant_compress_off)
    CardGroup(title = { Text(stringResource(R.string.assistant_compress_section)) }) {
        item(
            onClick = onPrecompactClick,
            headlineContent = { Text(stringResource(R.string.assistant_compress_precompact)) },
            trailingContent = { ValuePill(text = CompressWheels.percentOrOff(compress.precompactPercent, offLabel)) },
        )
        item(
            onClick = onTriggerClick,
            headlineContent = { Text(stringResource(R.string.assistant_compress_threshold)) },
            trailingContent = { ValuePill(text = CompressWheels.percentOrOff(compress.triggerPercent, offLabel)) },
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

// 整数档位滚轮宿主（四项比例共用）：条目表与初始索引由调用方给。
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
