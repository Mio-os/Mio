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

// 采样参数滚轮档位数（步长 0.05：温度 0..2 共 40 tick，Top-p 0..1 共 20 tick；档位文字生成见 component/AssistantModelConfigParts.kt）
private const val TemperatureTickCount = 40
private const val TopPTickCount = 20

/** 压缩方式枚举的落库前 id（仅 UI 内部约定，不进库）。 */
private const val CompressModeManual = "manual"
private const val CompressModeAuto = "auto"

/**
 * 模型配置页的**七个弹层宿主**（自 [AssistantModelConfigScreen] 拆出；压缩
 * 改独立分区后压缩三弹层〔方式枚举 + 触发/保留两滚轮〕自采样滚轮件分家）：
 * 两个 [ModelPickerSheet]（聊天模型 / 压缩模型）+ 两个 [ParamWheelSheet]（温度 / Top-p）
 * + [CompressSheets]（压缩方式 / 触发比例 / 保留比例）。
 *
 * [open] = 当前开着的那个（`null` = 都关；同一时刻至多一个，见 [ConfigSheet]）。
 * [models] = **可选聊天模型清单**（上游已按 chatSelectable 过滤只剩 CHAT 类型，拍板；
 * 已绑非聊天模型的名字解析在上游吃全量清单，不经本件）。
 * 每个宿主都吃 `show = open == 本档`，确认即写库 + [onClose]（与拆前「先 viewModel 后置 false」逐字同序）。
 * 滚轮/弹窗类宿主另需并入 `assistant != null` 守卫（助手未就绪不弹层；[ModelPickerSheet] 内部自带等价守卫，
 * 因为它收的是可空 `currentModelId`——`a?.modelId == null` ⟺ `a == null`）。
 *
 * 本件只做分发：三个子件各守单 Composable 60 行闸。
 */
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

/** 两个模型选择弹层（聊天模型 / 压缩模型），见 [AssistantModelConfigSheets]。 */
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
        // 空串 = 未配置（软引用口径，见 Assistant.modelId / TaskModelResolver）；确认后同「选中」一样写库 + 关弹层
        onDeselect = {
            viewModel.onModelSelect("")
            onClose()
        },
        onDismiss = onClose,
    )
    ModelPickerSheet(
        show = open == ConfigSheet.CompressModel, models = models,
        // 与主件胶囊同源（TaskModelResolver，方案 §3.1 铁律）：弹层里打勾的那张 = 胶囊显示的那张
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

/** 两个采样滚轮（温度 / Top-p），见 [AssistantModelConfigSheets]。 */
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

/**
 * 压缩三弹层：压缩方式枚举（[SingleOptionPickerDialog]，选中即写库）
 * + 触发比例 / 保留比例两把滚轮（档位表与换算走公共件 [CompressWheels]，表内无「关闭」档——
 * 关自动的语义由方式枚举的「手动」承担）。
 */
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