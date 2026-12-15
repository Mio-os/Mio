package com.mine.mio.feature.automation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.WorkEnvRepository
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.chatSelectable
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlin.reflect.KProperty1

class AutomationBindingsViewModel(
    private val automation: AutomationRepository,
    presets: PresetRepository,
    private val regexes: RegexGroupRepository,
    private val sessions: SessionRepository,
    knowledge: KnowledgeBaseRepository,
    models: ModelRepository,
    workspaces: WorkEnvRepository,
    videos: com.mine.mio.core.domain.repository.VideoProfileRepository,
    advanced: com.mine.mio.core.domain.repository.AdvancedImageProfileRepository,
) : ViewModel() {
    private val presets = presets.presets.onStart { emit(emptyList()) }
    private val resources = combine(
        knowledge.knowledgeBases.onStart { emit(emptyList()) },
        models.models.onStart { emit(emptyList()) },
        workspaces.workEnvs.onStart { emit(emptyList()) },
        advanced.profiles.onStart { emit(emptyList()) },
        videos.profiles.onStart { emit(emptyList()) },
    ) {
        bases, candidates, environments, profiles, videoProfiles ->
        AutomationBindingResources(
            knowledge = bases,
            advancedProfiles = profiles,
            videoProfiles = videoProfiles,
            images = candidates.filter { it.type == ModelType.IMAGE },
            workspaces = environments,
            compressModels = candidates.chatSelectable(),
        )
    }

    internal fun state(id: String) = state(observe(id))

    internal fun state(task: Flow<AutomationTask?>) = combine(
        task, presets, groups(task), resources, ::AutomationBindingsUiState,
    )

    private fun observe(id: String) = automation.tasks.map { it.firstOrNull { task -> task.id == id } }.distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun groups(task: Flow<AutomationTask?>) = task.map { it?.let { task -> task.anchorType to task.anchorId } }
        .distinctUntilChanged().flatMapLatest { anchor ->
            when (anchor?.first) {
                "SESSION" -> sessions.observeById(anchor.second)
                    .map { it?.assistantId?.takeIf { id -> id.isNotBlank() } }
                    .onStart { emit(null) }
                else -> flowOf(null)
            }
        }.distinctUntilChanged().flatMapLatest { assistantId ->
            regexes.groupsWithCount
                .map { groups ->
                    AutomationBindingGroups(groups.filter { it.ownerAssistantId == null || it.ownerAssistantId == assistantId })
                }
                .onStart { emit(AutomationBindingGroups()) }
        }

    fun write(id: String, field: KProperty1<SessionConfig, *>, transform: ((SessionConfig) -> SessionConfig)? = null) {
        viewModelScope.launch { automation.updateBinding(id, field, transform) }
    }
}
