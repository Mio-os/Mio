package com.mine.minechat.feature.automation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.repository.FlowRepository
import com.mine.minechat.core.domain.repository.KnowledgeBaseRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.RegexGroupRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.WorkEnvRepository
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.model.AgentConfigScope
import com.mine.minechat.core.model.AgentConfigSource
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.chatSelectable
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.reflect.KProperty1

class AutomationBindingsViewModel(
    private val automation: AutomationRepository,
    assistants: AssistantRepository,
    presets: PresetRepository,
    private val books: WorldBookRepository,
    private val regexes: RegexGroupRepository,
    private val sessions: SessionRepository,
    knowledge: KnowledgeBaseRepository,
    models: ModelRepository,
    workspaces: WorkEnvRepository,
    flows: FlowRepository,
) : ViewModel() {
    private val assistants = assistants.assistants
    private val presets = presets.presets
    private val resources = combine(knowledge.knowledgeBases, models.models, workspaces.workEnvs, flows.flows) {
        bases, candidates, environments, graphs ->
        AutomationBindingResources(
            knowledge = bases,
            images = candidates.filter { it.type == ModelType.IMAGE },
            workspaces = environments,
            compressModels = candidates.chatSelectable(),
            flows = graphs,
        )
    }

    internal fun state(id: String) = state(observe(id))

    internal fun state(task: Flow<AutomationTask?>) = combine(
        task, assistants, presets, groups(task), resources, ::AutomationBindingsUiState,
    )

    private fun observe(id: String) = automation.tasks.map { it.firstOrNull { task -> task.id == id } }.distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun groups(task: Flow<AutomationTask?>) = task.map { it?.let { task -> task.anchorType to task.anchorId } }
        .distinctUntilChanged().flatMapLatest { anchor ->
            when (anchor?.first) {
                "ASSISTANT" -> flowOf(anchor.second)
                "SESSION" -> sessions.observeById(anchor.second).map { it?.assistantId }
                else -> flowOf(null)
            }
        }.distinctUntilChanged().flatMapLatest { assistantId ->
            val privateBooks = assistantId?.let(books::observePrivateForAssistant) ?: flowOf(emptyList())
            combine(books.globalWorldBooks, privateBooks, regexes.groupsWithCount) { shared, owned, groups ->
                AutomationBindingGroups(shared + owned, groups.filter { it.ownerAssistantId == null || it.ownerAssistantId == assistantId })
            }
        }

    fun setSource(id: String, assistantId: String) {
        viewModelScope.launch {
            val source = if (assistantId.isBlank()) AgentConfigSource(AgentConfigScope.GLOBAL)
                else AgentConfigSource(AgentConfigScope.ASSISTANT, assistantId)
            automation.setConfigBase(id, source)
        }
    }

    fun write(id: String, field: KProperty1<SessionConfig, *>, transform: ((SessionConfig) -> SessionConfig)? = null) {
        viewModelScope.launch { automation.updateBinding(id, field, transform) }
    }
}
