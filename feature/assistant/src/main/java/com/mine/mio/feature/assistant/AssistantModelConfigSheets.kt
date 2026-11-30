package com.mine.mio.feature.assistant

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.CompressWheels
import com.mine.mio.core.model.Assistant
import com.mine.mio.feature.assistant.component.ChoiceWheelSheet

// 模型配置页弹层宿主：按 [open] 分发压缩四弹层（均统一使用 WheelSheet 滚轮）。
@Composable
internal fun AssistantModelConfigSheets(
    open: ConfigSheet?,
    assistant: Assistant?,
    onClose: () -> Unit,
    viewModel: AssistantEditViewModel,
) {
    CompressSheets(open = open, assistant = assistant, onClose = onClose, viewModel = viewModel)
}

// 压缩四弹层：压缩方式 / 触发 / 保留 / 压缩比滚轮（档位表走公共件 CompressWheels）。
@Composable
private fun CompressSheets(
    open: ConfigSheet?,
    assistant: Assistant?,
    onClose: () -> Unit,
    viewModel: AssistantEditViewModel,
) {
    val a = assistant ?: return
    ChoiceWheelSheet(
        show = open == ConfigSheet.CompressMode,
        title = stringResource(R.string.assistant_compress_mode),
        entries = CompressWheels.modeEntries(
            thresholdLabel = stringResource(R.string.assistant_compress_mode_threshold),
            precompactLabel = stringResource(R.string.assistant_compress_mode_precompact),
        ),
        initialIndex = CompressWheels.modeIndex(a.compressPrecompact),
        onConfirm = { index ->
            viewModel.onCompressModeChange(CompressWheels.modeIsPrecompact(index))
            onClose()
        },
        onDismiss = onClose,
    )
    ChoiceWheelSheet(
        show = open == ConfigSheet.CompressTrigger,
        title = stringResource(R.string.assistant_compress_threshold),
        entries = CompressWheels.triggerEntries(),
        initialIndex = CompressWheels.triggerIndex(a.compressTriggerPercent),
        onConfirm = { index ->
            viewModel.onCompressTriggerPercentChange(CompressWheels.triggerValue(index))
            onClose()
        },
        onDismiss = onClose,
    )
    ChoiceWheelSheet(
        show = open == ConfigSheet.CompressKeep,
        title = stringResource(R.string.assistant_compress_keep),
        entries = CompressWheels.keepEntries(),
        initialIndex = CompressWheels.keepIndex(a.compressKeepPercent),
        onConfirm = { index ->
            viewModel.onCompressKeepPercentChange(CompressWheels.keepValue(index))
            onClose()
        },
        onDismiss = onClose,
    )
    ChoiceWheelSheet(
        show = open == ConfigSheet.CompressRatio,
        title = stringResource(R.string.assistant_compress_ratio),
        entries = CompressWheels.ratioEntries(),
        initialIndex = CompressWheels.ratioIndex(a.compressRatio),
        onConfirm = { index ->
            viewModel.onCompressRatioChange(CompressWheels.ratioValue(index))
            onClose()
        },
        onDismiss = onClose,
    )
}