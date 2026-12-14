package com.mine.mio.feature.chat.composer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.remote.ActiveServerState
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.WorkspaceRepository
import com.mine.mio.core.domain.session.SessionConfigAccess
import com.mine.mio.core.domain.session.SessionConfigOwner
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.RegexGroup
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.WorkspaceHooksStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal class SessionConfigViewModel(
    private val configs: SessionConfigAccess,
    assistantRepo: AssistantRepository,
    private val sessionRepo: SessionRepository,
    presetRepo: PresetRepository,
    regexRepo: RegexGroupRepository,
    private val workspaceRepo: WorkspaceRepository? = null,
    serverNodes: ServerNodesController? = null,
) : ViewModel() {

    val activeServerState: StateFlow<ActiveServerState> =
        serverNodes?.activeState ?: MutableStateFlow(ActiveServerState())

    val assistants: StateFlow<List<Assistant>> = assistantRepo.assistants
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val presets: StateFlow<List<TavernPreset>> = presetRepo.presets
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val regexScripts: StateFlow<List<RegexGroup>> = regexRepo.groupsWithCount
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun observeAssistantId(owner: SessionConfigOwner): Flow<String> {
        val sid = owner.sessionId
        return if (sid.isNullOrBlank()) {
            flowOf(owner.assistantId)
        } else {
            sessionRepo.observeById(sid).map { it?.assistantId ?: owner.assistantId }
        }
    }

    fun selectPreset(owner: SessionConfigOwner, presetId: String) =
        viewModelScope.launch { configs.selectPreset(owner, presetId) }

    fun selectRegex(owner: SessionConfigOwner, scriptId: String) =
        viewModelScope.launch { configs.toggleRegex(owner, scriptId) }

    fun clearRegex(owner: SessionConfigOwner) = viewModelScope.launch { configs.clearRegex(owner) }

    fun selectCompressModel(owner: SessionConfigOwner, modelId: String) =
        viewModelScope.launch { configs.setCompressModel(owner, modelId) }

    fun setCompressPrecompactPercent(owner: SessionConfigOwner, percent: Int) =
        viewModelScope.launch { configs.setCompressPrecompactPercent(owner, percent) }

    fun setCompressTrigger(owner: SessionConfigOwner, percent: Int) =
        viewModelScope.launch { configs.setCompressTrigger(owner, percent) }

    fun setCompressKeep(owner: SessionConfigOwner, percent: Int) =
        viewModelScope.launch { configs.setCompressKeep(owner, percent) }

    fun setCompressRatio(owner: SessionConfigOwner, ratio: Int) =
        viewModelScope.launch { configs.setCompressRatio(owner, ratio) }

    fun setCompressParams(owner: SessionConfigOwner, ratio: Int, keepPercent: Int) =
        viewModelScope.launch { configs.setCompressParams(owner, ratio, keepPercent) }

    fun resetToGlobal(owner: SessionConfigOwner) =
        viewModelScope.launch { configs.resetToGlobal(owner) }

    fun setSandboxMode(owner: SessionConfigOwner, strict: Boolean) =
        viewModelScope.launch { configs.setSandboxMode(owner, if (strict) "strict" else "off") }

    fun setSandboxNetwork(owner: SessionConfigOwner, allowNetwork: Boolean) =
        viewModelScope.launch { configs.setSandboxNetwork(owner, if (allowNetwork) "inherit" else "deny") }

    fun setAutoCheckpoints(owner: SessionConfigOwner, enabled: Boolean) =
        viewModelScope.launch { configs.setAutoCheckpoints(owner, enabled) }

    suspend fun inspectWorkspaceHooks(workspaceId: String): WorkspaceHooksStatus? {
        val repo = workspaceRepo ?: return null
        if (workspaceId.isBlank()) return null
        return runCatching { repo.inspectHooks(workspaceId) }.getOrNull()
    }

    suspend fun revokeWorkspaceHooks(workspaceId: String): WorkspaceHooksStatus? {
        val repo = workspaceRepo ?: return null
        if (workspaceId.isBlank()) return null
        return runCatching {
            repo.revokeHooks(workspaceId)
            repo.inspectHooks(workspaceId)
        }.getOrNull()
    }
}
