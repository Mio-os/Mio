package com.mine.minechat.feature.globalconfig.component

import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.ValuePill
import com.mine.minechat.core.designsystem.component.WideCapsule
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.globalconfig.GlobalConfigUiState
import com.mine.minechat.feature.globalconfig.R

/**
 * 全局配置页四个分区气泡（无状态，只读 `state` + 发 [GlobalConfigActions]）。
 *
 * 版式口径：**行尾值胶囊**（[ValuePill]）表达「单个值」（注入方式/温度/Top-p/三个压缩数），
 * **行下宽胶囊**（[WideCapsule]）表达「绑定对象的名字」（模型/预设/世界书/正则/知识库/工作区）——
 * 与助手页「模型配置」「Tavern 绑定」两页同件同尺寸，跨页面不出现第二种胶囊。
 * 世界书/正则两行带总开关（`worldBookEnabled` / `regexEnabled`），绑了但关掉 = 不消费。
 */
@Composable
internal fun GlobalParamSection(config: SessionConfig, actions: GlobalConfigActions) {
    val offLabel = stringResource(R.string.global_config_off)
    CardGroup(title = { Text(stringResource(R.string.global_config_section_params)) }) {
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.PromptMode) },
            headlineContent = { Text(stringResource(R.string.global_config_prompt_mode)) },
            trailingContent = {
                ValuePill(text = stringResource(promptModeLabelRes(config.promptMode)))
            },
        )
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.Temperature) },
            headlineContent = { Text(stringResource(R.string.global_config_temperature)) },
            trailingContent = { ValuePill(text = paramDisplay(config.temperature, offLabel)) },
        )
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.TopP) },
            headlineContent = { Text(stringResource(R.string.global_config_top_p)) },
            trailingContent = { ValuePill(text = paramDisplay(config.topP, offLabel)) },
        )
    }
}

@Composable
internal fun GlobalCompressSection(state: GlobalConfigUiState, actions: GlobalConfigActions) {
    val config = state.config
    val offLabel = stringResource(R.string.global_config_off)
    val noneSelected = stringResource(R.string.global_config_none_selected)
    CardGroup(title = { Text(stringResource(R.string.global_config_section_compress)) }) {
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.CompressModel) },
            headlineContent = { Text(stringResource(R.string.global_config_compress_model)) },
            supportingContent = { WideCapsule(text = state.compressModelName, noneText = noneSelected) },
        )
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.CompressTrigger) },
            headlineContent = { Text(stringResource(R.string.global_config_compress_trigger)) },
            trailingContent = {
                ValuePill(text = triggerDisplay(config.compressTriggerPercent, offLabel))
            },
        )
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.CompressKeep) },
            headlineContent = { Text(stringResource(R.string.global_config_compress_keep)) },
            trailingContent = { ValuePill(text = "${config.compressKeepPercent}%") },
        )
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.CompressTarget) },
            headlineContent = { Text(stringResource(R.string.global_config_compress_target)) },
            trailingContent = { ValuePill(text = config.compressTargetTokens.toString()) },
        )
    }
}

@Composable
internal fun GlobalBindingSection(state: GlobalConfigUiState, actions: GlobalConfigActions) {
    val config = state.config
    val noneBound = stringResource(R.string.global_config_none_binding)
    CardGroup(title = { Text(stringResource(R.string.global_config_section_binding)) }) {
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.Preset) },
            headlineContent = { Text(stringResource(R.string.global_config_preset)) },
            supportingContent = { WideCapsule(text = state.presetName, noneText = noneBound) },
        )
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.WorldBooks) },
            headlineContent = { Text(stringResource(R.string.global_config_world_book)) },
            supportingContent = { WideCapsule(text = state.worldBookNames, noneText = noneBound) },
            trailingContent = {
                Switch(
                    checked = config.worldBookEnabled,
                    onCheckedChange = actions.toggleWorldBookEnabled,
                )
            },
        )
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.RegexScripts) },
            headlineContent = { Text(stringResource(R.string.global_config_regex)) },
            supportingContent = { WideCapsule(text = state.regexNames, noneText = noneBound) },
            trailingContent = {
                Switch(
                    checked = config.regexEnabled,
                    onCheckedChange = actions.toggleRegexEnabled,
                )
            },
        )
    }
}

@Composable
internal fun GlobalReferenceSection(state: GlobalConfigUiState, actions: GlobalConfigActions) {
    val noneBound = stringResource(R.string.global_config_none_binding)
    CardGroup(title = { Text(stringResource(R.string.global_config_section_reference)) }) {
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.KnowledgeBase) },
            headlineContent = { Text(stringResource(R.string.global_config_knowledge)) },
            supportingContent = { WideCapsule(text = state.knowledgeBaseName, noneText = noneBound) },
        )
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.WorkEnv) },
            headlineContent = { Text(stringResource(R.string.global_config_workenv)) },
            supportingContent = { WideCapsule(text = state.workEnvName, noneText = noneBound) },
        )
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.ImageModel) },
            headlineContent = { Text(stringResource(R.string.global_config_image_model)) },
            supportingContent = { WideCapsule(text = state.imageModelName, noneText = noneBound) },
        )
    }
}

/** 注入方式 → 文案资源（`SIMPLE` = 普通提示 / `PRESET` = 预设，两值封顶，无第三档）。 */
private fun promptModeLabelRes(mode: PromptMode): Int = when (mode) {
    PromptMode.SIMPLE -> R.string.global_config_prompt_mode_simple
    PromptMode.PRESET -> R.string.global_config_prompt_mode_preset
}
