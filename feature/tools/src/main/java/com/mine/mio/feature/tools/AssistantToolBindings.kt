package com.mine.mio.feature.tools

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.ConfigurationBinding
import com.mine.mio.core.designsystem.component.rememberConfigurationModelBinding
import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.WorkEnvRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.chatSelectable
import com.mine.mio.feature.tools.component.KnowledgeBindDialog
import com.mine.mio.feature.tools.component.WorkEnvBindDialog
import org.koin.compose.koinInject

private enum class AssistantBindingPicker { Knowledge, Workspace }

@Composable
fun AssistantToolBindings(
    assistant: Assistant?,
    onKnowledgeSelect: (String) -> Unit,
    onWorkspaceSelect: (String) -> Unit,
    onImageModelSelect: (String) -> Unit,
    onCompressModelSelect: (String) -> Unit,
    onAdvancedSelect: (String) -> Unit,
    onVideoSelect: (String) -> Unit,
) {
    val knowledgeRepo: KnowledgeBaseRepository = koinInject()
    val workEnvRepo: WorkEnvRepository = koinInject()
    val modelRepo: ModelRepository = koinInject()
    val workEnvFlow = remember(workEnvRepo) { workEnvRepo.workEnvs }
    val knowledgeBases by knowledgeRepo.knowledgeBases.collectAsStateWithLifecycle(emptyList())
    val workEnvs by workEnvFlow.collectAsStateWithLifecycle(emptyList())
    val models by modelRepo.models.collectAsStateWithLifecycle(emptyList())
    val imageModels = remember(models) { models.filter { it.type == ModelType.IMAGE } }
    var picker by remember(assistant?.id) { mutableStateOf<AssistantBindingPicker?>(null) }
    val config = assistant?.let(SessionConfig::of) ?: SessionConfig()
    val image = rememberConfigurationModelBinding(ConfigurationBinding.ImageModel, config.imageModelId,
        imageModels, onImageModelSelect)
    val advanced = advancedProfileBinding(config.advancedImageProfileId, onAdvancedSelect)
    val video = videoProfileBinding(config.videoProfileId, onVideoSelect)
    val compress = rememberConfigurationModelBinding(ConfigurationBinding.CompressModel, config.compressModelId,
        remember(models) { models.chatSelectable() }, onCompressModelSelect)
    ToolResourceBindingRows(
        config, knowledgeBases, workEnvs,
        onKnowledge = { picker = AssistantBindingPicker.Knowledge },
        onWorkspace = { picker = AssistantBindingPicker.Workspace },
        onClearKnowledge = { onKnowledgeSelect("") },
        onClearWorkspace = { onWorkspaceSelect("") },
        callItems = { image(); advanced(); video(); compress() },
        agentItems = {},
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
        null -> Unit
    }
}
