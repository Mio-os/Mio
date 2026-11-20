package com.mine.minechat.feature.tools

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.ConfigurationBinding
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.rememberConfigurationBindingPicker
import com.mine.minechat.core.designsystem.component.rememberConfigurationModelBinding
import com.mine.minechat.core.domain.repository.FlowRepository
import com.mine.minechat.core.domain.repository.KnowledgeBaseRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.WorkEnvRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.chatSelectable
import com.mine.minechat.feature.tools.component.ImageModelBindDialog
import com.mine.minechat.feature.tools.component.KnowledgeBindDialog
import com.mine.minechat.feature.tools.component.WorkEnvBindDialog
import org.koin.compose.koinInject

private enum class AssistantBindingPicker { Knowledge, Workspace, ImageModel }

@Composable
fun AssistantToolBindings(
    assistant: Assistant?,
    onKnowledgeSelect: (String) -> Unit,
    onWorkspaceSelect: (String) -> Unit,
    onImageModelSelect: (String) -> Unit,
    onCompressModelSelect: (String) -> Unit,
    onFlowSelect: (String) -> Unit,
    onAdvancedSelect: (String) -> Unit,
    onVideoSelect: (String) -> Unit,
) {
    val knowledgeRepo: KnowledgeBaseRepository = koinInject()
    val workEnvRepo: WorkEnvRepository = koinInject()
    val modelRepo: ModelRepository = koinInject()
    val flowRepo: FlowRepository = koinInject()
    val workEnvFlow = remember(workEnvRepo) { workEnvRepo.workEnvs }
    val knowledgeBases by knowledgeRepo.knowledgeBases.collectAsStateWithLifecycle(emptyList())
    val workEnvs by workEnvFlow.collectAsStateWithLifecycle(emptyList())
    val models by modelRepo.models.collectAsStateWithLifecycle(emptyList())
    val flows by flowRepo.flows.collectAsStateWithLifecycle(emptyList())
    val imageModels = remember(models) { models.filter { it.type == ModelType.IMAGE } }
    var picker by remember(assistant?.id) { mutableStateOf<AssistantBindingPicker?>(null) }
    val config = assistant?.let(SessionConfig::of) ?: SessionConfig()
    val advanced = advancedProfileBinding(config.advancedImageProfileId, onAdvancedSelect)
    val video = videoProfileBinding(config.videoProfileId, onVideoSelect)
    val compress = rememberConfigurationModelBinding(ConfigurationBinding.CompressModel, config.compressModelId,
        remember(models) { models.chatSelectable() }, onCompressModelSelect)
    val flow = rememberConfigurationBindingPicker(ConfigurationBinding.Flow, config.flowId,
        remember(flows) { flows.map { OptionPickerItem(it.id, it.name.ifBlank { it.id }) } }, onFlowSelect)
    ToolResourceBindingRows(
        config, knowledgeBases, workEnvs, imageModels,
        onKnowledge = { picker = AssistantBindingPicker.Knowledge },
        onWorkspace = { picker = AssistantBindingPicker.Workspace },
        onImageModel = { picker = AssistantBindingPicker.ImageModel },
        onClearKnowledge = { onKnowledgeSelect("") },
        onClearWorkspace = { onWorkspaceSelect("") },
        onClearImageModel = { onImageModelSelect("") },
        callItems = { advanced(); video(); compress() },
        agentItems = flow,
    )
    if (assistant == null) return
    val dismiss = { picker = null }
    when (picker) {
        AssistantBindingPicker.Knowledge -> KnowledgeBindDialog(
            knowledgeBases, config.knowledgeBaseId,
            onSelect = {
                onKnowledgeSelect(it)
                dismiss()
            },
            onDismiss = dismiss,
        )
        AssistantBindingPicker.Workspace -> WorkEnvBindDialog(
            workEnvs, config.workenvId,
            onSelect = {
                onWorkspaceSelect(it)
                dismiss()
            },
            onDismiss = dismiss,
        )
        AssistantBindingPicker.ImageModel -> ImageModelBindDialog(
            imageModels, config.imageModelId,
            onSelect = {
                onImageModelSelect(it)
                dismiss()
            },
            onDismiss = dismiss,
        )
        null -> Unit
    }
}
