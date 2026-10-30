package com.mine.minechat.feature.globalconfig.component

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.CompressWheels
import com.mine.minechat.core.designsystem.component.ModelSelectSheet
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.core.designsystem.component.WheelSheet
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.BUILTIN_PRESET_ID
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.feature.globalconfig.GlobalConfigUiState
import com.mine.minechat.feature.globalconfig.R

/**
 * 本页全部弹层的唯一挂载点：按 [picker] 分发，`null` = 没有弹层打开。
 *
 * 弹层全走**现成公共件**，本模块不另造选择器：
 * - 单选 = `SingleOptionPickerDialog`（= 聊天注入页那颗：点行即选即关、行样式 EntityOptionRow）；
 * - 模型 = `ModelSelectSheet`（= 助手模型配置页那颗，长按当前项解绑）；
 * - 采样/压缩比例 = `WheelSheet`（密码锁滚轮，档位表与换算走公共件 [CompressWheels]）。
 */
@Composable
internal fun GlobalConfigPickerHosts(
    picker: GlobalConfigPicker?,
    state: GlobalConfigUiState,
    actions: GlobalConfigActions,
    onDismiss: () -> Unit,
) {
    val config = state.config
    val untitled = stringResource(R.string.global_config_untitled)
    when (picker) {
        null -> Unit
        GlobalConfigPicker.PromptMode -> BindingPicker(
            titleRes = R.string.global_config_pick_inject_mode,
            options = listOf(
                OptionPickerItem(PromptMode.SIMPLE.name, stringResource(R.string.global_config_prompt_mode_simple)),
                OptionPickerItem(PromptMode.PRESET.name, stringResource(R.string.global_config_prompt_mode_preset)),
            ),
            selectedId = config.promptMode.name,
            onSelect = { actions.writePromptMode(PromptMode.ofColumn(it)) },
            onDismiss = onDismiss,
        )
        GlobalConfigPicker.Preset -> BindingPicker(
            titleRes = R.string.global_config_pick_preset,
            options = state.presets.map { OptionPickerItem(it.id, it.name.ifBlank { untitled }) },
            selectedId = config.presetId.ifBlank { BUILTIN_PRESET_ID },
            onSelect = actions.writePreset,
            onDismiss = onDismiss,
        )
        GlobalConfigPicker.WorldBook -> BindingPicker(
            titleRes = R.string.global_config_pick_world_book,
            options = unbindableOptions(state.worldBooks.map { OptionPickerItem(it.id, it.name) }),
            selectedId = config.referencedWorldBookIds.firstOrNull().orEmpty(),
            onSelect = { id -> if (id.isEmpty()) actions.clearWorldBook() else actions.writeWorldBook(id) },
            onDismiss = onDismiss,
        )
        GlobalConfigPicker.Regex -> BindingPicker(
            titleRes = R.string.global_config_pick_regex,
            options = unbindableOptions(state.regexScripts.map { OptionPickerItem(it.id, it.name) }),
            selectedId = config.referencedRegexScriptIds.firstOrNull().orEmpty(),
            onSelect = { id -> if (id.isEmpty()) actions.clearRegex() else actions.writeRegex(id) },
            onDismiss = onDismiss,
        )
        GlobalConfigPicker.KnowledgeBase -> BindingPicker(
            titleRes = R.string.global_config_pick_knowledge,
            options = unbindableOptions(state.knowledgeBases.map { OptionPickerItem(it.id, it.name) }),
            selectedId = config.knowledgeBaseId,
            onSelect = actions.writeKnowledgeBase,
            onDismiss = onDismiss,
        )
        GlobalConfigPicker.WorkEnv -> BindingPicker(
            titleRes = R.string.global_config_pick_workenv,
            options = unbindableOptions(state.workEnvs.map { OptionPickerItem(it.id, it.name) }),
            selectedId = config.workenvId,
            onSelect = actions.writeWorkEnv,
            onDismiss = onDismiss,
        )
        GlobalConfigPicker.ImageModel ->
            ModelPicker(state.imageModels, config.imageModelId, actions.writeImageModel, onDismiss)
        GlobalConfigPicker.CompressModel ->
            ModelPicker(state.chatModels, config.compressModelId, actions.writeCompressModel, onDismiss)
        GlobalConfigPicker.ChatModel ->
            ModelPicker(state.chatModels, config.chatModelId, actions.writeChatModel, onDismiss)
        GlobalConfigPicker.CompressMode -> BindingPicker(
            titleRes = R.string.global_config_pick_compress_mode,
            options = listOf(
                OptionPickerItem(
                    CompressModeManualId,
                    stringResource(R.string.global_config_compress_mode_manual),
                ),
                OptionPickerItem(
                    CompressModeAutoId,
                    stringResource(R.string.global_config_compress_mode_auto),
                ),
            ),
            selectedId = if (config.compressTriggerPercent > 0) CompressModeAutoId else CompressModeManualId,
            onSelect = { actions.writeCompressMode(it == CompressModeAutoId) },
            onDismiss = onDismiss,
        )
        GlobalConfigPicker.CompressTrigger -> CompressWheelPicker(
            title = stringResource(R.string.global_config_compress_trigger),
            entries = CompressWheels.triggerEntries(),
            initialIndex = CompressWheels.triggerIndex(config.compressTriggerPercent),
            onPick = { actions.writeCompressTrigger(CompressWheels.triggerValue(it)) },
            onDismiss = onDismiss,
        )
        GlobalConfigPicker.CompressKeep -> CompressWheelPicker(
            title = stringResource(R.string.global_config_compress_keep),
            entries = CompressWheels.keepEntries(),
            initialIndex = CompressWheels.keepIndex(config.compressKeepPercent),
            onPick = { actions.writeCompressKeep(CompressWheels.keepValue(it)) },
            onDismiss = onDismiss,
        )
        GlobalConfigPicker.CompressRatio -> CompressWheelPicker(
            title = stringResource(R.string.global_config_compress_ratio),
            entries = CompressWheels.ratioEntries(),
            initialIndex = CompressWheels.ratioIndex(config.compressRatio),
            onPick = { actions.writeCompressRatio(CompressWheels.ratioValue(it)) },
            onDismiss = onDismiss,
        )
        GlobalConfigPicker.Temperature -> ParamWheelPicker(
            titleRes = R.string.global_config_temperature,
            tickCount = TemperatureTickCount,
            value = config.temperature,
            onPick = actions.writeTemperature,
            onDismiss = onDismiss,
        )
        GlobalConfigPicker.TopP -> ParamWheelPicker(
            titleRes = R.string.global_config_top_p,
            tickCount = TopPTickCount,
            value = config.topP,
            onPick = actions.writeTopP,
            onDismiss = onDismiss,
        )
    }
}

/** 压缩方式枚举的 UI 内部 id（不进库；存储是派生：手动 ⇔ 触发档 `OFF`）。 */
private const val CompressModeManualId = "manual"
private const val CompressModeAutoId = "auto"

/** 单选弹层壳：`title` 走资源，选项/选中/回传由调用方算好（四种绑定共用）。 */
@Composable
private fun BindingPicker(
    @StringRes titleRes: Int,
    options: List<OptionPickerItem>,
    selectedId: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    SingleOptionPickerDialog(
        title = stringResource(titleRes),
        options = options,
        selectedId = selectedId,
        onSelect = onSelect,
        onDismiss = onDismiss,
    )
}

/** 候选表可解绑：最前面固定一条空 id 的「不使用」（选中 = 当前未绑定）。 */
@Composable
private fun unbindableOptions(options: List<OptionPickerItem>): List<OptionPickerItem> =
    listOf(OptionPickerItem("", stringResource(R.string.global_config_unbound))) + options


/** 压缩比例滚轮（触发 / 保留）：档位表与换算走公共件 [CompressWheels]，确认即写库即关。 */
@Composable
private fun CompressWheelPicker(
    title: String,
    entries: List<String>,
    initialIndex: Int,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    WheelSheet(
        title = title,
        entries = entries,
        initialIndex = initialIndex,
        onConfirm = { index ->
            onPick(index)
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}

/** 采样滚轮（温度 / Top-p）：首档「关闭」= 该键不进请求体。 */
@Composable
private fun ParamWheelPicker(
    @StringRes titleRes: Int,
    tickCount: Int,
    value: Float?,
    onPick: (Float?) -> Unit,
    onDismiss: () -> Unit,
) {
    val offLabel = stringResource(R.string.global_config_off)
    WheelSheet(
        title = stringResource(titleRes),
        entries = paramEntries(offLabel, tickCount),
        initialIndex = paramIndex(value, tickCount),
        onConfirm = { index ->
            onPick(paramValueAt(index))
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}

/** 模型选择（压缩模型 / 生图模型）：公共 `ModelSelectSheet`，长按当前项 = 解绑（该键写空串）。 */
@Composable
private fun ModelPicker(
    models: List<ModelInfo>,
    currentModelId: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    ModelSelectSheet(
        models = models,
        currentModelId = currentModelId,
        onSelect = { id ->
            onSelect(id)
            onDismiss()
        },
        onDismiss = onDismiss,
        onDeselect = {
            onSelect("")
            onDismiss()
        },
    )
}
