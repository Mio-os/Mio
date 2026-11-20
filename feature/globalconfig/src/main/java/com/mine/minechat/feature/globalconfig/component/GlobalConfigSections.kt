package com.mine.minechat.feature.globalconfig.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.BindingSection
import com.mine.minechat.core.designsystem.component.BindingSectionCard
import com.mine.minechat.core.designsystem.component.ConfigurationBinding
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.configurationBindingItem
import com.mine.minechat.core.designsystem.component.rememberConfigurationBindingPicker
import com.mine.minechat.core.designsystem.component.rememberConfigurationModelBinding
import com.mine.minechat.core.designsystem.component.AppPopover
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.ModelCapsule
import com.mine.minechat.core.designsystem.component.ModelSelectMenu
import com.mine.minechat.core.designsystem.component.ValuePill
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.globalconfig.GlobalConfigUiState
import com.mine.minechat.feature.globalconfig.R

// 全局模型页保留默认聊天模型和压缩参数。
@Composable
internal fun GlobalModelTab(state: GlobalConfigUiState, actions: GlobalConfigActions) {
    val config = state.config
    val noneSelected = stringResource(R.string.global_config_none_selected)
    var showChatModel by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
        CardGroup(title = { Text(stringResource(R.string.global_config_section_model_select)) }) {
            item(
                onClick = { showChatModel = !showChatModel },
                headlineContent = {
                    ModelMenuHeadline(
                        titleRes = R.string.global_config_chat_model,
                        models = remember(state.models) { state.chatModels },
                        currentModelId = config.chatModelId,
                        expanded = showChatModel,
                        onSelect = { actions.writeChatModel(it); showChatModel = false },
                        onDismiss = { showChatModel = false },
                    )
                },
                supportingContent = {
                    ModelRowSupport(
                        descRes = R.string.global_config_chat_model_desc,
                        modelName = state.chatModelName,
                        noneSelected = noneSelected,
                    )
                },
            )

        }
        GlobalCompressSection(config = config, actions = actions)
    }
}

// 模型行头：标题 + 行内锚定的平铺模型菜单（长按当前项 = 解绑写空串）。
// 开合收口在 AppPopover：开着时二次点本行 = 收（点击落在拦截层，不穿透到行）。
@Composable
private fun ModelMenuHeadline(
    titleRes: Int,
    models: List<ModelInfo>,
    currentModelId: String,
    expanded: Boolean,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AppPopover(expanded = expanded, onDismiss = onDismiss) {
        Text(text = stringResource(titleRes))
        ModelSelectMenu(
            models = models,
            currentModelId = currentModelId,
            onSelect = onSelect,
            onDismissRequest = onDismiss,
            expanded = expanded,
            onDeselect = { onSelect(""); onDismiss() },
        )
    }
}

// 模型行副内容：副标题 + 模型宽胶囊气泡。
@Composable
private fun ModelRowSupport(descRes: Int, modelName: String?, noneSelected: String) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        Text(
            text = stringResource(descRes),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.textColors.secondary,
        )
        ModelCapsule(modelName = modelName, noneText = noneSelected)
    }
}

// 「上下文压缩」分区：方式枚举（存储派生，不新增键）+ 触发/保留/压缩比三行。
@Composable
private fun GlobalCompressSection(config: SessionConfig, actions: GlobalConfigActions) {
    val auto = config.compressTriggerPercent > 0
    CardGroup(title = { Text(stringResource(R.string.global_config_compress)) }) {
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.CompressMode) },
            headlineContent = { Text(stringResource(R.string.global_config_compress_mode)) },
            trailingContent = {
                ValuePill(
                    text = stringResource(
                        if (auto) R.string.global_config_compress_mode_auto
                        else R.string.global_config_compress_mode_manual,
                    ),
                )
            },
        )
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.CompressTrigger) },
            headlineContent = { Text(stringResource(R.string.global_config_compress_trigger)) },
            trailingContent = { ValuePill(text = "${config.compressTriggerPercent}%") },
        )
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.CompressKeep) },
            headlineContent = { Text(stringResource(R.string.global_config_compress_keep)) },
            trailingContent = { ValuePill(text = "${config.compressKeepPercent}%") },
        )
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.CompressRatio) },
            headlineContent = { Text(stringResource(R.string.global_config_compress_ratio)) },
            trailingContent = { ValuePill(text = "${config.compressRatio}") },
        )
    }
}

@Composable
internal fun GlobalBindingTab(state: GlobalConfigUiState, actions: GlobalConfigActions) {
    val config = state.config
    val advanced = rememberConfigurationBindingPicker(ConfigurationBinding.AdvancedImage, config.advancedImageProfileId,
        remember(state.advancedProfiles) { state.advancedProfiles.map { OptionPickerItem(it.id, it.name) } }, actions.writeAdvancedImage)
    val video = rememberConfigurationBindingPicker(ConfigurationBinding.Video, config.videoProfileId,
        remember(state.videoProfiles) { state.videoProfiles.map { OptionPickerItem(it.id, it.name) } }, actions.writeVideo)
    val image = rememberConfigurationModelBinding(ConfigurationBinding.ImageModel, config.imageModelId,
        remember(state.models) { state.imageModels }, actions.writeImageModel)
    val compress = rememberConfigurationModelBinding(ConfigurationBinding.CompressModel, config.compressModelId,
        remember(state.models) { state.chatModels }, actions.writeCompressModel)
    val flow = rememberConfigurationBindingPicker(ConfigurationBinding.Flow, config.flowId,
        remember(state.flows) { state.flows.map { OptionPickerItem(it.id, it.name.ifBlank { it.id }) } }, actions.writeFlow)

    BindingSectionCard(BindingSection.Prompt) {
        configurationBindingItem(ConfigurationBinding.Preset, state.presetName,
            onClick = { actions.openPicker(GlobalConfigPicker.Preset) },
            onClear = if (config.presetId.isNotBlank()) ({ actions.writePreset("") }) else null)
        configurationBindingItem(ConfigurationBinding.WorldBook, state.worldBookName,
            onClick = { actions.openPicker(GlobalConfigPicker.WorldBook) },
            onClear = actions.clearWorldBook.takeIf { config.worldBookGroupIds.isNotEmpty() })
        configurationBindingItem(ConfigurationBinding.Regex, state.regexName,
            onClick = { actions.openPicker(GlobalConfigPicker.Regex) },
            onClear = actions.clearRegex.takeIf { config.regexGroupIds.isNotEmpty() })
    }
    BindingSectionCard(BindingSection.Calls) {
        image()
        advanced()
        video()
        compress()
    }
    BindingSectionCard(BindingSection.Agent) {
        flow()
        configurationBindingItem(ConfigurationBinding.Knowledge, state.knowledgeBaseName,
            onClick = { actions.openPicker(GlobalConfigPicker.KnowledgeBase) },
            onClear = if (config.knowledgeBaseId.isNotBlank()) ({ actions.writeKnowledgeBase("") }) else null)
        configurationBindingItem(ConfigurationBinding.Workspace, state.workEnvName,
            onClick = { actions.openPicker(GlobalConfigPicker.WorkEnv) },
            onClear = if (config.workenvId.isNotBlank()) ({ actions.writeWorkEnv("") }) else null)
    }
}
