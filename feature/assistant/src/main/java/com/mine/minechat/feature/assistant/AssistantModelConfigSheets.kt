package com.mine.minechat.feature.assistant

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.model.DEFAULT_COMPRESS_KEEP_PERCENT
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.feature.assistant.component.ChoiceWheelSheet
import com.mine.minechat.feature.assistant.component.ModelPickerSheet
import com.mine.minechat.feature.assistant.component.ParamWheelSheet
import com.mine.minechat.feature.assistant.component.keepPercentEntries
import com.mine.minechat.feature.assistant.component.keepPercentIndex
import com.mine.minechat.feature.assistant.component.keepPercentValue
import com.mine.minechat.feature.assistant.component.triggerPercentEntries
import com.mine.minechat.feature.assistant.component.triggerPercentIndex
import com.mine.minechat.feature.assistant.component.triggerPercentValue
import com.mine.minechat.core.domain.task.TaskModelResolver
import com.mine.minechat.core.model.Assistant

// 采样参数滚轮档位数（步长 0.05：温度 0..2 共 40 tick，Top-p 0..1 共 20 tick；档位文字生成见 component/AssistantModelConfigParts.kt）
private const val TemperatureTickCount = 40
private const val TopPTickCount = 20

/**
 * 模型配置页的**六个弹层宿主**（2026-09-27 自 [AssistantModelConfigScreen] 拆出）：
 * 两个 [ModelPickerSheet]（聊天模型 / 压缩模型）+ 两个 [ParamWheelSheet]（温度 / Top-p）
 * + 两个 [ChoiceWheelSheet]（触发比例 / 保留比例）。
 *
 * [open] = 当前开着的那个（`null` = 都关；同一时刻至多一个，见 [ConfigSheet]）。
 * [models] = **可选聊天模型清单**（上游已按 chatSelectable 过滤只剩 CHAT 类型，2026-09-29 拍板；
 * 已绑非聊天模型的名字解析在上游吃全量清单，不经本件）。
 * 每个宿主都吃 `show = open == 本档`，确认即写库 + [onClose]（与拆前「先 viewModel 后置 false」逐字同序）。
 * 滚轮类宿主另需并入 `assistant != null` 守卫（助手未就绪不弹层；[ModelPickerSheet] 内部自带等价守卫，
 * 因为它收的是可空 `currentModelId`——`a?.modelId == null` ⟺ `a == null`）。
 *
 * 本件只做分发：两个子件各守单 Composable 60 行闸（六个宿主并排就是 74 行）。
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

/** 四个参数滚轮（温度 / Top-p / 触发比例 / 保留比例），见 [AssistantModelConfigSheets]。 */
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
    ChoiceWheelSheet(
        show = open == ConfigSheet.CompressTrigger && assistant != null,
        title = stringResource(R.string.assistant_compress_threshold),
        entries = triggerPercentEntries(stringResource(R.string.assistant_param_off)),
        initialIndex = triggerPercentIndex(assistant?.compressTriggerPercent ?: 0),
        onConfirm = { index ->
            viewModel.onCompressTriggerPercentChange(triggerPercentValue(index))
            onClose()
        },
        onDismiss = onClose,
    )
    ChoiceWheelSheet(
        show = open == ConfigSheet.CompressKeep && assistant != null,
        title = stringResource(R.string.assistant_compress_keep),
        entries = keepPercentEntries(),
        initialIndex = keepPercentIndex(assistant?.compressKeepPercent ?: DEFAULT_COMPRESS_KEEP_PERCENT),
        onConfirm = { index ->
            viewModel.onCompressKeepPercentChange(keepPercentValue(index))
            onClose()
        },
        onDismiss = onClose,
    )
}