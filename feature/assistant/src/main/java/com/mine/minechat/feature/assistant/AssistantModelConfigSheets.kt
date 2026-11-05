package com.mine.minechat.feature.assistant

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.CompressWheels
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.core.domain.task.TaskModelResolver
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.feature.assistant.component.ChoiceWheelSheet
import com.mine.minechat.feature.assistant.component.ModelPickerSheet
import com.mine.minechat.feature.assistant.component.ParamWheelSheet

// 采样参数滚轮档位数（步长 0.05：温度 40 tick，Top-p 20 tick）
private const val TemperatureTickCount = 40
private const val TopPTickCount = 20

// 压缩方式枚举的落库前 id（仅 UI 内部约定，不进库）。
private const val CompressModeManual = "manual"
private const val CompressModeAuto = "auto"

// 模型配置页弹层宿主：按 [open] 分发给三个私有子件（模型选择 / 采样滚轮 / 压缩三弹层）。
@Composable
internal fun AssistantModelConfigSheets(
    open: ConfigSheet?,
    assistant: Assistant?,
    models: List<ModelInfo>,
    onClose: () -> Unit,
    viewModel: AssistantEditViewModel,
) {
    ModelPickerSheets(open = open, assistant = assistant, models = models, onClose = onClose, viewModel = viewModel)
    ParamWheelSheets(open = open, assistant = assistant, onClose = onClose, viewModel = viewModel)
    CompressSheets(open = open, assistant = assistant, onClose = onClose, viewModel = viewModel)
}

// 两个模型选择弹层（聊天模型 / 压缩模型）。
@Composable
private fun ModelPickerSheets(
    open: ConfigSheet?,
    assistant: Assistant?,
    models: List<ModelInfo>,
    onClose: () -> Unit,
    viewModel: AssistantEditViewModel,
) {
    ModelPickerSheet(
        show = open == ConfigSheet.Model, models = models, currentModelId = assistant?.modelId,
        onSelect = { id ->
            viewModel.onModelSelect(id)
            onClose()
        },
        // 空串 = 未配置（软引用口径）；确认后写库 + 关弹层
        onDeselect = {
            viewModel.onModelSelect("")
            onClose()
        },
        onDismiss = onClose,
    )
    ModelPickerSheet(
        show = open == ConfigSheet.CompressModel, models = models,
        // 与主件胶囊同源（TaskModelResolver）：弹层里打勾的那张 = 胶囊显示的那张
        currentModelId = assistant?.let { TaskModelResolver.compressModelId(it) },
        onSelect = { id ->
            viewModel.onCompressModelSelect(id)
            onClose()
        },
        onDeselect = {
            viewModel.onCompressModelSelect("")
            onClose()
        },
        onDismiss = onClose,
    )
}

// 两个采样滚轮（温度 / Top-p）。
@Composable
private fun ParamWheelSheets(
    open: ConfigSheet?,
    assistant: Assistant?,
    onClose: () -> Unit,
    viewModel: AssistantEditViewModel,
) {
    ParamWheelSheet(
        show = open == ConfigSheet.Temperature && assistant != null,
        title = stringResource(R.string.assistant_temperature),
        tickCount = TemperatureTickCount, value = assistant?.temperature,
        onConfirm = { v ->
            viewModel.onTemperatureChange(v)
            onClose()
        },
        onDismiss = onClose,
    )
    ParamWheelSheet(
        show = open == ConfigSheet.TopP && assistant != null,
        title = stringResource(R.string.assistant_top_p),
        tickCount = TopPTickCount, value = assistant?.topP,
        onConfirm = { v ->
            viewModel.onTopPChange(v)
            onClose()
        },
        onDismiss = onClose,
    )
}

// 压缩三弹层：方式枚举弹窗 + 触发 / 保留 / 压缩比滚轮（档位表走公共件 CompressWheels）。
@Composable
private fun CompressSheets(
    open: ConfigSheet?,
    assistant: Assistant?,
    onClose: () -> Unit,
    viewModel: AssistantEditViewModel,
) {
    val a = assistant ?: return
    if (open == ConfigSheet.CompressMode) {
        SingleOptionPickerDialog(
            title = stringResource(R.string.assistant_compress_mode),
            options = listOf(
                OptionPickerItem(CompressModeManual, stringResource(R.string.assistant_compress_mode_manual)),
                OptionPickerItem(CompressModeAuto, stringResource(R.string.assistant_compress_mode_auto)),
            ),
            selectedId = if (a.compressTriggerPercent > 0) CompressModeAuto else CompressModeManual,
            onSelect = { id ->
                viewModel.onCompressModeChange(id == CompressModeAuto)
                onClose()
            },
            onDismiss = onClose,
        )
    }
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