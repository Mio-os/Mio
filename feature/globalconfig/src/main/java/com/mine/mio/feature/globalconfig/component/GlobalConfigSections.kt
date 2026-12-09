package com.mine.mio.feature.globalconfig.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.BindingSection
import com.mine.mio.core.designsystem.component.BindingSectionCard
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.CompressWheels
import com.mine.mio.core.designsystem.component.ConfigurationBinding
import com.mine.mio.core.designsystem.component.OptionPickerItem
import com.mine.mio.core.designsystem.component.ValuePill
import com.mine.mio.core.designsystem.component.configurationBindingItem
import com.mine.mio.core.designsystem.component.rememberConfigurationBindingPicker
import com.mine.mio.core.designsystem.component.rememberConfigurationModelBinding
import com.mine.mio.core.designsystem.component.rememberModelBinding
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.feature.globalconfig.GlobalConfigUiState
import com.mine.mio.feature.globalconfig.R

// 全局模型页保留默认聊天模型和压缩参数。
@Composable
internal fun GlobalModelTab(state: GlobalConfigUiState, actions: GlobalConfigActions) {
    val config = state.config
    val chatModel = rememberModelBinding(
        title = stringResource(R.string.global_config_chat_model),
        selectedId = config.chatModelId,
        models = remember(state.models) { state.chatModels },
        onSelect = actions.writeChatModel,
        description = stringResource(R.string.global_config_chat_model_desc),
        noneText = stringResource(R.string.global_config_none_selected),
        selectedModel = remember(state.models, config.chatModelId) {
            state.models.firstOrNull { it.id == config.chatModelId }
        },
    )
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
        CardGroup(title = { Text(stringResource(R.string.global_config_section_model_select)) }) {
            chatModel()
        }
        GlobalCompressSection(config = config, actions = actions)
    }
}

// 「上下文压缩」分区：预压缩比例 / 触顶压缩比例 / 保留比例 / 压缩比四行。
@Composable
private fun GlobalCompressSection(config: SessionConfig, actions: GlobalConfigActions) {
    val offLabel = stringResource(R.string.global_config_compress_off)
    CardGroup(title = { Text(stringResource(R.string.global_config_compress)) }) {
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.CompressPrecompact) },
            headlineContent = { Text(stringResource(R.string.global_config_compress_precompact)) },
            trailingContent = {
                ValuePill(text = CompressWheels.percentOrOff(config.compressPrecompactPercent, offLabel))
            },
        )
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.CompressTrigger) },
            headlineContent = { Text(stringResource(R.string.global_config_compress_trigger)) },
            trailingContent = {
                ValuePill(text = CompressWheels.percentOrOff(config.compressTriggerPercent, offLabel))
            },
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

    BindingSectionCard(BindingSection.Prompt) {
        configurationBindingItem(ConfigurationBinding.Assistant, state.assistantName,
            onClick = { actions.openPicker(GlobalConfigPicker.Assistant) },
            onClear = if (config.defaultAssistantId.isNotBlank()) ({ actions.writeDefaultAssistant("") }) else null)
        configurationBindingItem(ConfigurationBinding.Preset, state.presetName,
            onClick = { actions.openPicker(GlobalConfigPicker.Preset) },
            onClear = if (config.presetId.isNotBlank()) ({ actions.writePreset("") }) else null)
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
        configurationBindingItem(ConfigurationBinding.Knowledge, state.knowledgeBaseName,
            onClick = { actions.openPicker(GlobalConfigPicker.KnowledgeBase) },
            onClear = if (config.knowledgeBaseId.isNotBlank()) ({ actions.writeKnowledgeBase("") }) else null)
        configurationBindingItem(ConfigurationBinding.Workspace, state.workEnvName,
            onClick = { actions.openPicker(GlobalConfigPicker.WorkEnv) },
            onClear = if (config.workenvId.isNotBlank()) ({ actions.writeWorkEnv("") }) else null)
    }
}
