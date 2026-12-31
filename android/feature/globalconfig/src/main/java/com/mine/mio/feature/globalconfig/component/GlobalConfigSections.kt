package com.mine.mio.feature.globalconfig.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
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
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.BUILTIN_PRESET_ID
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.formatSandboxBackendLabel
import com.mine.mio.feature.globalconfig.GlobalConfigUiState
import com.mine.mio.feature.globalconfig.R
import com.mine.mio.core.designsystem.component.MioSwitch
import com.mine.mio.core.designsystem.theme.mioSpacing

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
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.l)) {
        CardGroup(title = { Text(stringResource(R.string.global_config_section_model_select)) }) {
            chatModel()
        }
        GlobalCompressSection(config = config, actions = actions)
        GlobalSandboxSection(state = state, actions = actions)
    }
}

// 「安全沙箱与代码快照」分区：严格 OS 沙箱开关、沙箱联网策略与 Shadow-Git 回合快照。
@Composable
private fun GlobalSandboxSection(state: GlobalConfigUiState, actions: GlobalConfigActions) {
    val config = state.config
    val strictOn = config.sandboxMode.equals("strict", ignoreCase = true)
    val backendDesc = state.sandboxBackend?.takeIf(String::isNotBlank)?.let {
        val status = if (state.sandboxReady) "就绪" else "未就绪"
        "${formatSandboxBackendLabel(it)} · $status"
    }
    CardGroup(title = { Text("安全沙箱与代码快照") }) {
        if (state.hasSandboxCap) {
            item(
                onClick = { actions.writeSandboxMode(!strictOn) },
                headlineContent = { Text("严格 OS 沙箱（Strict）") },
                supportingContent = {
                    Text(
                        text = buildString {
                            append("文件工具锁死工作区根目录，Shell 强制经由系统沙箱隔离执行")
                            if (backendDesc != null) append("（$backendDesc）")
                        },
                        color = if (strictOn && backendDesc != null && !state.sandboxReady) {
                            MaterialTheme.textColors.danger
                        } else {
                            MaterialTheme.textColors.secondary
                        },
                    )
                },
                trailingContent = {
                    MioSwitch(checked = strictOn, onCheckedChange = actions.writeSandboxMode)
                },
            )
            if (strictOn) {
                val allowNet = !config.sandboxNetwork.equals("deny", ignoreCase = true)
                item(
                    onClick = { actions.writeSandboxNetwork(!allowNet) },
                    headlineContent = { Text("沙箱内允许联网") },
                    supportingContent = { Text("关闭后将在支持的系统沙箱中断开子进程网络访问") },
                    trailingContent = {
                        MioSwitch(checked = allowNet, onCheckedChange = actions.writeSandboxNetwork)
                    },
                )
            }
        }
        item(
            onClick = { actions.writeAutoCheckpoints(!config.autoCheckpoints) },
            headlineContent = { Text("回合自动代码快照（Shadow-Git）") },
            supportingContent = { Text("写入文件前自动拍轻量快照以便回滚（跳过 >5 MB 文件，保留 30 条）") },
            trailingContent = {
                MioSwitch(checked = config.autoCheckpoints, onCheckedChange = actions.writeAutoCheckpoints)
            },
        )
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
            supportingContent = { Text(stringResource(R.string.global_config_compress_ceiling_hint)) },
            trailingContent = {
                ValuePill(text = CompressWheels.percentOrOff(config.compressPrecompactPercent, offLabel))
            },
        )
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.CompressTrigger) },
            headlineContent = { Text(stringResource(R.string.global_config_compress_trigger)) },
            supportingContent = { Text(stringResource(R.string.global_config_compress_ceiling_hint)) },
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

    val effectivePresetId = state.effectivePresetId
    BindingSectionCard(BindingSection.Prompt) {
        configurationBindingItem(ConfigurationBinding.Assistant, state.assistantName,
            onClick = { actions.openPicker(GlobalConfigPicker.Assistant) },
            onClear = if (config.defaultAssistantId.isNotBlank()) ({ actions.writeDefaultAssistant("") }) else null)
        configurationBindingItem(ConfigurationBinding.Preset, state.presetName,
            onClick = { actions.openPicker(GlobalConfigPicker.Preset) },
            onClear = if (effectivePresetId != BUILTIN_PRESET_ID) ({ actions.writePreset(BUILTIN_PRESET_ID) }) else null)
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
        if (state.showLinuxContainer) {
            configurationBindingItem(ConfigurationBinding.Workspace, state.containerName,
                onClick = { actions.openPicker(GlobalConfigPicker.Container) },
                onClear = if (config.containerId.isNotBlank()) ({ actions.writeContainer("") }) else null)
        }
    }
}
