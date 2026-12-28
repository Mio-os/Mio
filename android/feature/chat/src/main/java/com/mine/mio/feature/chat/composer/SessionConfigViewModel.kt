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
import com.mine.mio.core.model.ProjectSkillFileContent
import com.mine.mio.core.model.ProjectSkillStatus
import com.mine.mio.core.model.RegexGroup
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.WorkspaceHooksStatus
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.emptyFlow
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

    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    val activeServerState: StateFlow<ActiveServerState> =
        serverNodes?.activeState ?: MutableStateFlow(ActiveServerState())

    val projectSkillsRevision: Flow<Long>
        get() = workspaceRepo?.projectSkillsRevision ?: emptyFlow()

    val assistants: StateFlow<List<Assistant>> = assistantRepo.assistants
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val presets: StateFlow<List<TavernPreset>> = presetRepo.presets
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val regexScripts: StateFlow<List<RegexGroup>> = regexRepo.groupsWithCount
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun observeAssistantId(owner: SessionConfigOwner): Flow<String> {
        val sid = owner.sessionId
        return if (sid.isNullOrBlank()) {
            configs.observe(owner).map { it?.defaultAssistantId.orEmpty() }
        } else {
            sessionRepo.observeById(sid).map { it?.assistantId ?: owner.assistantId }
        }
    }

    private fun launchSafe(action: String, block: suspend () -> Unit) = viewModelScope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MineLog.w("SessionConfigViewModel", "$action 失败", e)
            _errors.tryEmit(e.message?.takeIf { it.isNotBlank() } ?: "$action 失败")
        }
    }

    fun selectDraftAssistant(owner: SessionConfigOwner, assistantId: String) =
        launchSafe("设置草稿助手") { configs.update(owner) { it.copy(defaultAssistantId = assistantId.trim()) } }

    fun selectPreset(owner: SessionConfigOwner, presetId: String) =
        launchSafe("切换预设") { configs.selectPreset(owner, presetId) }

    fun selectRegex(owner: SessionConfigOwner, scriptId: String) =
        launchSafe("切换正则分组") { configs.toggleRegex(owner, scriptId) }

    fun clearRegex(owner: SessionConfigOwner) =
        launchSafe("清空正则分组") { configs.clearRegex(owner) }

    fun selectCompressModel(owner: SessionConfigOwner, modelId: String) =
        launchSafe("设置压缩模型") { configs.setCompressModel(owner, modelId) }

    fun setCompressPrecompactPercent(owner: SessionConfigOwner, percent: Int) =
        launchSafe("设置预压缩阈值") { configs.setCompressPrecompactPercent(owner, percent) }

    fun setCompressTrigger(owner: SessionConfigOwner, percent: Int) =
        launchSafe("设置触发压缩阈值") { configs.setCompressTrigger(owner, percent) }

    fun setCompressKeep(owner: SessionConfigOwner, percent: Int) =
        launchSafe("设置保留比例") { configs.setCompressKeep(owner, percent) }

    fun setCompressRatio(owner: SessionConfigOwner, ratio: Int) =
        launchSafe("设置压缩比率") { configs.setCompressRatio(owner, ratio) }

    fun setCompressParams(owner: SessionConfigOwner, ratio: Int, keepPercent: Int) =
        launchSafe("设置压缩参数") { configs.setCompressParams(owner, ratio, keepPercent) }

    fun observeDraftOverrideCount(owner: SessionConfigOwner): Flow<Int> =
        configs.observeDraftPatch(owner).map { it.size }

    suspend fun promoteDraftToWorkspaceDefault(owner: SessionConfigOwner): Result<Boolean> = try {
        Result.success(configs.promoteDraftToWorkspaceDefault(owner))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        MineLog.w("SessionConfigViewModel", "设为工作区默认失败", e)
        Result.failure(e)
    }

    suspend fun resetToWorkspaceDefault(owner: SessionConfigOwner): Result<Unit> = try {
        configs.resetToWorkspaceDefault(owner)
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        MineLog.w("SessionConfigViewModel", "恢复工作区默认失败", e)
        Result.failure(e)
    }

    fun setSandboxMode(owner: SessionConfigOwner, strict: Boolean) =
        launchSafe("切换沙盒模式") { configs.setSandboxMode(owner, if (strict) "strict" else "off") }

    fun setSandboxNetwork(owner: SessionConfigOwner, allowNetwork: Boolean) =
        launchSafe("切换沙盒联网") { configs.setSandboxNetwork(owner, if (allowNetwork) "inherit" else "deny") }

    fun setAutoCheckpoints(owner: SessionConfigOwner, enabled: Boolean) =
        launchSafe("切换自动检查点") { configs.setAutoCheckpoints(owner, enabled) }

    suspend fun inspectWorkspaceHooks(workspaceId: String): WorkspaceHooksStatus? {
        val repo = workspaceRepo ?: return null
        if (workspaceId.isBlank()) return null
        return try {
            repo.inspectHooks(workspaceId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MineLog.w("SessionConfigViewModel", "检查工作区钩子失败: $workspaceId", e)
            null
        }
    }

    suspend fun revokeWorkspaceHooks(workspaceId: String): WorkspaceHooksStatus? {
        val repo = workspaceRepo ?: return null
        if (workspaceId.isBlank()) return null
        return try {
            repo.revokeHooks(workspaceId)
            repo.inspectHooks(workspaceId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MineLog.w("SessionConfigViewModel", "撤销工作区钩子失败: $workspaceId", e)
            _errors.tryEmit(e.message?.takeIf { it.isNotBlank() } ?: "撤销钩子信任失败")
            null
        }
    }

    suspend fun inspectProjectSkills(workspaceId: String): List<ProjectSkillStatus> {
        val repo = workspaceRepo ?: return emptyList()
        if (workspaceId.isBlank()) return emptyList()
        return try {
            repo.inspectProjectSkills(workspaceId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MineLog.w("SessionConfigViewModel", "检查工作区项目技能失败: $workspaceId", e)
            emptyList()
        }
    }

    suspend fun readProjectSkillFile(
        workspaceId: String,
        path: String,
        file: String,
    ): ProjectSkillFileContent {
        val repo = workspaceRepo ?: throw UnsupportedOperationException("当前节点不支持读取项目技能文件")
        return repo.readProjectSkillFile(workspaceId, path, file)
    }

    suspend fun trustProjectSkill(
        workspaceId: String,
        path: String,
        sha256: String?,
    ): List<ProjectSkillStatus>? {
        val repo = workspaceRepo ?: return null
        if (workspaceId.isBlank() || path.isBlank()) return null
        return try {
            val updated = repo.trustProjectSkill(workspaceId, path, sha256)
            val refreshed = repo.inspectProjectSkills(workspaceId)
            if (updated == null || !updated.trusted || refreshed.none { it.relPath == path && it.trusted }) {
                _errors.tryEmit("信任项目技能失败")
                return null
            }
            refreshed
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MineLog.w("SessionConfigViewModel", "信任工作区项目技能失败: $workspaceId $path", e)
            _errors.tryEmit(e.message?.takeIf { it.isNotBlank() } ?: "信任项目技能失败")
            null
        }
    }

    suspend fun revokeProjectSkill(
        workspaceId: String,
        path: String,
    ): List<ProjectSkillStatus>? {
        val repo = workspaceRepo ?: return null
        if (workspaceId.isBlank() || path.isBlank()) return null
        return try {
            val ok = repo.revokeProjectSkill(workspaceId, path)
            if (!ok) {
                _errors.tryEmit("撤销项目技能信任失败")
                return null
            }
            repo.inspectProjectSkills(workspaceId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MineLog.w("SessionConfigViewModel", "撤销工作区项目技能失败: $workspaceId $path", e)
            _errors.tryEmit(e.message?.takeIf { it.isNotBlank() } ?: "撤销项目技能信任失败")
            null
        }
    }
}
