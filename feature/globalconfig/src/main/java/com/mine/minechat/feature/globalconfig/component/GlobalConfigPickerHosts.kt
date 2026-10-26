package com.mine.minechat.feature.globalconfig.component

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.ModelSelectSheet
import com.mine.minechat.core.designsystem.component.WheelSheet
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.feature.globalconfig.GlobalConfigUiState
import com.mine.minechat.feature.globalconfig.R

/**
 * 本页全部弹层的唯一挂载点：按 [picker] 分发，每个弹层确认后**自己收窗**（[onDismiss] 由调用方给，
 * `null` = 没有弹层打开，什么都不挂）。
 *
 * 值一律**现读** `state.config`：弹层打开期间的库变化不会把它锁在旧值上。
 * 收窗语义统一 = 「确认即写 + 关」/「取消只关」（多选另外按草稿处理，见 [MultiChoiceDialog]）。
 */
@Composable
internal fun GlobalConfigPickerHosts(
    picker: GlobalConfigPicker?,
    state: GlobalConfigUiState,
    actions: GlobalConfigActions,
    onDismiss: () -> Unit,
) {
    val config = state.config
    when (picker) {
        null -> Unit
        GlobalConfigPicker.PromptMode -> PromptModePicker(config.promptMode, actions.writePromptMode, onDismiss)
        GlobalConfigPicker.Temperature ->
            ParamWheelPicker(R.string.global_config_temperature, TemperatureTickCount, config.temperature, actions.writeTemperature, onDismiss)
        GlobalConfigPicker.TopP ->
            ParamWheelPicker(R.string.global_config_top_p, TopPTickCount, config.topP, actions.writeTopP, onDismiss)
        GlobalConfigPicker.CompressModel ->
            ModelPicker(state.chatModels, config.compressModelId, actions.writeCompressModel, onDismiss)
        GlobalConfigPicker.ImageModel ->
            ModelPicker(state.imageModels, config.imageModelId, actions.writeImageModel, onDismiss)
        GlobalConfigPicker.CompressTrigger -> TriggerWheelPicker(config.compressTriggerPercent, actions.writeCompressTrigger, onDismiss)
        GlobalConfigPicker.CompressKeep -> KeepWheelPicker(config.compressKeepPercent, actions.writeCompressKeep, onDismiss)
        GlobalConfigPicker.CompressTarget -> TargetWheelPicker(config.compressTargetTokens, actions.writeCompressTarget, onDismiss)
        GlobalConfigPicker.Preset, GlobalConfigPicker.WorldBooks, GlobalConfigPicker.RegexScripts,
        GlobalConfigPicker.KnowledgeBase, GlobalConfigPicker.WorkEnv,
        -> BindingPickerHost(picker, state, actions, onDismiss)
    }
}

/** 五类绑定弹层（预设 / 世界书 / 正则 / 知识库 / 工作环境）：候选清单来自 state，回写只走对应 write 口。 */
@Composable
private fun BindingPickerHost(
    picker: GlobalConfigPicker,
    state: GlobalConfigUiState,
    actions: GlobalConfigActions,
    onDismiss: () -> Unit,
) {
    val config = state.config
    when (picker) {
        GlobalConfigPicker.Preset -> BindingPicker(
            titleRes = R.string.global_config_pick_preset,
            options = state.presets.map { GlobalConfigOption(it.id, it.name) },
            selectedKey = config.presetId,
            onSelect = actions.writePreset,
            onDismiss = onDismiss,
        )
        GlobalConfigPicker.WorldBooks -> MultiBindingPicker(
            titleRes = R.string.global_config_pick_world_book,
            options = state.worldBooks.map { GlobalConfigOption(it.id, it.name) },
            selectedKeys = config.referencedWorldBookIds,
            onConfirm = actions.writeWorldBooks,
            onDismiss = onDismiss,
        )
        GlobalConfigPicker.RegexScripts -> MultiBindingPicker(
            titleRes = R.string.global_config_pick_regex,
            options = state.regexScripts.map { GlobalConfigOption(it.id, it.name) },
            selectedKeys = config.referencedRegexScriptIds,
            onConfirm = actions.writeRegexScripts,
            onDismiss = onDismiss,
        )
        GlobalConfigPicker.KnowledgeBase -> BindingPicker(
            titleRes = R.string.global_config_pick_knowledge,
            options = state.knowledgeBases.map { GlobalConfigOption(it.id, it.name) },
            selectedKey = config.knowledgeBaseId,
            onSelect = actions.writeKnowledgeBase,
            onDismiss = onDismiss,
        )
        GlobalConfigPicker.WorkEnv -> BindingPicker(
            titleRes = R.string.global_config_pick_workenv,
            options = state.workEnvs.map { GlobalConfigOption(it.id, it.name) },
            selectedKey = config.workenvId,
            onSelect = actions.writeWorkEnv,
            onDismiss = onDismiss,
        )
        else -> Unit
    }
}

/** 注入方式二选一（`SIMPLE` / `PRESET`，两值封顶；`ofColumn` 兜未知值回落 `SIMPLE`）。 */
@Composable
private fun PromptModePicker(
    current: PromptMode,
    onSelect: (PromptMode) -> Unit,
    onDismiss: () -> Unit,
) {
    SingleChoiceDialog(
        title = stringResource(R.string.global_config_pick_prompt_mode),
        options = listOf(
            GlobalConfigOption(PromptMode.SIMPLE.name, stringResource(R.string.global_config_prompt_mode_simple)),
            GlobalConfigOption(PromptMode.PRESET.name, stringResource(R.string.global_config_prompt_mode_preset)),
        ),
        selectedKey = current.name,
        onSelect = { key -> onSelect(PromptMode.ofColumn(key)); onDismiss() },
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
    ValueWheelPicker(
        titleRes = titleRes,
        entries = paramEntries(offLabel, tickCount),
        initialIndex = paramIndex(value, tickCount),
        onPick = { index -> onPick(paramValueAt(index)) },
        onDismiss = onDismiss,
    )
}

@Composable
private fun TriggerWheelPicker(percent: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    ValueWheelPicker(
        titleRes = R.string.global_config_compress_trigger,
        entries = triggerEntries(stringResource(R.string.global_config_off)),
        initialIndex = triggerIndex(percent),
        onPick = { index -> onPick(triggerValueAt(index)) },
        onDismiss = onDismiss,
    )
}

@Composable
private fun KeepWheelPicker(percent: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    ValueWheelPicker(
        titleRes = R.string.global_config_compress_keep,
        entries = keepEntries(),
        initialIndex = keepIndex(percent),
        onPick = { index -> onPick(keepValueAt(index)) },
        onDismiss = onDismiss,
    )
}

@Composable
private fun TargetWheelPicker(tokens: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    ValueWheelPicker(
        titleRes = R.string.global_config_compress_target,
        entries = targetEntries(),
        initialIndex = targetIndex(tokens),
        onPick = { index -> onPick(targetValueAt(index)) },
        onDismiss = onDismiss,
    )
}

/** 滚轮壳：条目与初始索引由调用方算好，确认一条即回传索引并收窗。 */
@Composable
private fun ValueWheelPicker(
    @StringRes titleRes: Int,
    entries: List<String>,
    initialIndex: Int,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    WheelSheet(
        title = stringResource(titleRes),
        entries = entries,
        initialIndex = initialIndex,
        onConfirm = { index ->
            onPick(index)
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}

/** 单选绑定（预设 / 知识库 / 工作环境）：候选前固定一条「不使用」（key = 空串 = 解绑）。 */
@Composable
private fun BindingPicker(
    @StringRes titleRes: Int,
    options: List<GlobalConfigOption>,
    selectedKey: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    SingleChoiceDialog(
        title = stringResource(titleRes),
        options = listOf(GlobalConfigOption("", stringResource(R.string.global_config_unbound))) + options,
        selectedKey = selectedKey,
        onSelect = { key ->
            onSelect(key)
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}

/** 多选绑定（世界书 / 正则）：确认即整组回写，空选 = 未绑定。 */
@Composable
private fun MultiBindingPicker(
    @StringRes titleRes: Int,
    options: List<GlobalConfigOption>,
    selectedKeys: List<String>,
    onConfirm: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    MultiChoiceDialog(
        title = stringResource(titleRes),
        options = options,
        selectedKeys = selectedKeys,
        onConfirm = { keys ->
            onConfirm(keys)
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
