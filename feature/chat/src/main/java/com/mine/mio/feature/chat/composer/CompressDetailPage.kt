package com.mine.mio.feature.chat.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.CompressWheels
import com.mine.mio.core.designsystem.component.ValuePill
import com.mine.mio.core.designsystem.component.WheelSheet
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.DEFAULT_COMPRESS_KEEP_PERCENT
import com.mine.mio.core.model.DEFAULT_COMPRESS_RATIO
import com.mine.mio.core.model.DEFAULT_COMPRESS_TRIGGER_PERCENT
import com.mine.mio.core.model.effectiveCompressTriggerPercent
import com.mine.mio.feature.chat.R

private val compressActionHorizontalStart = 12.dp
private val compressActionHorizontalEnd = 2.dp
private val compressActionVertical = 4.dp

private enum class SessionCompressPicker { Mode, Trigger, Keep, Ratio }

// 会话压缩页：与全局配置统一使用 CardGroup + ValuePill + WheelSheet（压缩方式 / 触发比例 / 保留比例 / 压缩比），
// 并在右侧提供立即压缩触发入口（留空压缩模型时默认复用当前聊天模型）。
@Composable
internal fun CompressDetailBody(
    precompact: Boolean,
    triggerPercent: Int,
    keepPercent: Int,
    ratio: Int,
    onPrecompactChange: (Boolean) -> Unit,
    onTriggerChange: (Int) -> Unit,
    onKeepChange: (Int) -> Unit,
    onRatioChange: (Int) -> Unit,
    onCompressNow: () -> Unit,
) {
    var openPicker by remember { mutableStateOf<SessionCompressPicker?>(null) }
    val effectiveTrigger = effectiveCompressTriggerPercent(triggerPercent)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        CardGroup(
            title = { Text(stringResource(R.string.chat_config_section_params)) },
            titleAction = {
                TextButton(
                    onClick = onCompressNow,
                    contentPadding = PaddingValues(
                        start = compressActionHorizontalStart,
                        end = compressActionHorizontalEnd,
                        top = compressActionVertical,
                        bottom = compressActionVertical,
                    ),
                ) {
                    Text(stringResource(R.string.chat_config_compress_now))
                }
            },
        ) {
            item(
                onClick = { openPicker = SessionCompressPicker.Mode },
                headlineContent = { Text(stringResource(R.string.chat_config_compress_mode)) },
                trailingContent = {
                    ValuePill(
                        text = stringResource(
                            if (precompact) R.string.chat_config_compress_mode_precompact
                            else R.string.chat_config_compress_mode_threshold,
                        ),
                    )
                },
            )
            item(
                onClick = { openPicker = SessionCompressPicker.Trigger },
                headlineContent = { Text(stringResource(R.string.chat_config_compress_trigger_label)) },
                trailingContent = { ValuePill(text = "$effectiveTrigger%") },
            )
            item(
                onClick = { openPicker = SessionCompressPicker.Keep },
                headlineContent = { Text(stringResource(R.string.chat_config_compress_keep_label)) },
                trailingContent = { ValuePill(text = "$keepPercent%") },
            )
            item(
                onClick = { openPicker = SessionCompressPicker.Ratio },
                headlineContent = { Text(stringResource(R.string.chat_config_compress_ratio_label)) },
                trailingContent = { ValuePill(text = "$ratio") },
            )
        }
    }

    SessionCompressPickerHost(
        open = openPicker,
        precompact = precompact,
        triggerPercent = effectiveTrigger,
        keepPercent = keepPercent,
        ratio = ratio,
        onPrecompactChange = onPrecompactChange,
        onTriggerChange = onTriggerChange,
        onKeepChange = onKeepChange,
        onRatioChange = onRatioChange,
        onDismiss = { openPicker = null },
    )
}

@Composable
private fun SessionCompressPickerHost(
    open: SessionCompressPicker?,
    precompact: Boolean,
    triggerPercent: Int,
    keepPercent: Int,
    ratio: Int,
    onPrecompactChange: (Boolean) -> Unit,
    onTriggerChange: (Int) -> Unit,
    onKeepChange: (Int) -> Unit,
    onRatioChange: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    when (open) {
        null -> Unit
        SessionCompressPicker.Mode -> WheelSheet(
            title = stringResource(R.string.chat_config_compress_mode),
            entries = CompressWheels.modeEntries(
                thresholdLabel = stringResource(R.string.chat_config_compress_mode_threshold),
                precompactLabel = stringResource(R.string.chat_config_compress_mode_precompact),
            ),
            initialIndex = CompressWheels.modeIndex(precompact),
            onConfirm = { index -> onPrecompactChange(CompressWheels.modeIsPrecompact(index)); onDismiss() },
            onDismiss = onDismiss,
        )
        SessionCompressPicker.Trigger -> WheelSheet(
            title = stringResource(R.string.chat_config_compress_trigger_label),
            entries = CompressWheels.triggerEntries(),
            initialIndex = CompressWheels.triggerIndex(triggerPercent),
            onConfirm = { index -> onTriggerChange(CompressWheels.triggerValue(index)); onDismiss() },
            onDismiss = onDismiss,
        )
        SessionCompressPicker.Keep -> WheelSheet(
            title = stringResource(R.string.chat_config_compress_keep_label),
            entries = CompressWheels.keepEntries(),
            initialIndex = CompressWheels.keepIndex(keepPercent),
            onConfirm = { index -> onKeepChange(CompressWheels.keepValue(index)); onDismiss() },
            onDismiss = onDismiss,
        )
        SessionCompressPicker.Ratio -> WheelSheet(
            title = stringResource(R.string.chat_config_compress_ratio_label),
            entries = CompressWheels.ratioEntries(),
            initialIndex = CompressWheels.ratioIndex(ratio),
            onConfirm = { index -> onRatioChange(CompressWheels.ratioValue(index)); onDismiss() },
            onDismiss = onDismiss,
        )
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun CompressDetailBodyPreview() {
    MioTheme {
        CompressDetailBody(
            precompact = true,
            triggerPercent = DEFAULT_COMPRESS_TRIGGER_PERCENT,
            keepPercent = DEFAULT_COMPRESS_KEEP_PERCENT,
            ratio = DEFAULT_COMPRESS_RATIO,
            onPrecompactChange = {},
            onTriggerChange = {},
            onKeepChange = {},
            onRatioChange = {},
            onCompressNow = {},
        )
    }
}
