package com.mine.mio.feature.workenv

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.LinuxEnvRepository
import com.mine.mio.core.domain.repository.WorkEnvFileRepository
import com.mine.mio.core.domain.repository.WorkEnvRepository
import com.mine.mio.core.model.LinuxEnvStatus
import com.mine.mio.core.model.WorkEnvStats
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 弹窗瞬时状态（不进列表流）。
private data class ScreenOverlayState(
    val supportsContainer: Boolean = false,
    val showCreate: Boolean = false,
    val createName: String = "",
    val deleteTarget: WorkEnvSummary? = null,
)

// 工作环境列表页 ViewModel：管理多个独立容器/工具链环境（与工作区目录解耦）。
@OptIn(ExperimentalCoroutinesApi::class)
class WorkEnvViewModel(
    private val workEnvRepo: WorkEnvRepository,
    private val fileRepo: WorkEnvFileRepository,
    private val linuxEnvRepo: LinuxEnvRepository? = null,
) : ViewModel() {

    private val overlay = MutableStateFlow(ScreenOverlayState())
    private val statsCache = mutableMapOf<String, WorkEnvStats>()
    private val loadedStats = MutableStateFlow<Map<String, WorkEnvStats>>(emptyMap())
    private val requested = mutableSetOf<String>()

    private val containerStatuses = linuxEnvRepo?.status
        ?.onStart { emit(emptyMap()) }
        ?: flowOf(emptyMap())

    private val summaries: StateFlow<List<WorkEnvSummary>?> = workEnvRepo.workEnvs.flatMapLatest { envs ->
        if (envs.isEmpty()) {
            flowOf(emptyList())
        } else {
            combine(flowOf(envs), loadedStats, containerStatuses) { list, stats, statuses ->
                list.map { env ->
                    val cached = stats[env.id] ?: statsCache[env.id]
                    val status = statuses[env.id] ?: linuxEnvRepo?.statusOf(env.id) ?: LinuxEnvStatus.NotInstalled
                    WorkEnvSummary(
                        workEnv = env,
                        stats = cached ?: WorkEnvStats(0, 0L),
                        statsLoaded = cached != null,
                        containerStatus = status,
                    )
                }
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val uiState: StateFlow<WorkEnvUiState> = combine(summaries, overlay) { list, o ->
        WorkEnvUiState(
            summaries = list.orEmpty(),
            loaded = list != null,
            supportsContainer = o.supportsContainer,
            showCreateDialog = o.showCreate,
            createName = o.createName,
            deleteTarget = o.deleteTarget,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WorkEnvUiState(loaded = false))

    init {
        viewModelScope.launch {
            workEnvRepo.workEnvs.collect { envs ->
                envs.forEach { env ->
                    if (env.id in requested || statsCache.containsKey(env.id)) return@forEach
                    requested += env.id
                    viewModelScope.launch {
                        val stats = runCatching { fileRepo.stats(env.id) }.getOrNull()
                        if (stats != null) {
                            statsCache[env.id] = stats
                            loadedStats.update { it + (env.id to stats) }
                        } else {
                            requested -= env.id
                        }
                    }
                }
            }
        }
        viewModelScope.launch {
            val supports = runCatching { fileRepo.capabilities().supportsContainer }.getOrDefault(false)
            overlay.update { it.copy(supportsContainer = supports) }
        }
    }

    fun refreshStats(envId: String) {
        statsCache.remove(envId)
        requested -= envId
        viewModelScope.launch {
            val stats = runCatching { fileRepo.stats(envId) }.getOrNull() ?: return@launch
            requested += envId
            statsCache[envId] = stats
            loadedStats.update { it + (envId to stats) }
        }
    }

    fun onCreateClick() {
        overlay.update { it.copy(showCreate = true, createName = "") }
    }

    fun onCreateNameChange(name: String) {
        overlay.update { it.copy(createName = name) }
    }

    fun onDialogDismiss() {
        overlay.update { it.copy(showCreate = false, createName = "", deleteTarget = null) }
    }

    fun onCreateConfirm() {
        val name = overlay.value.createName.trim()
        if (name.isEmpty()) return
        overlay.update { it.copy(showCreate = false, createName = "") }
        viewModelScope.launch { workEnvRepo.create(name) }
    }

    fun onDeleteRequest(summary: WorkEnvSummary) {
        overlay.update { it.copy(deleteTarget = summary) }
    }

    fun onDeleteConfirm() {
        val target = overlay.value.deleteTarget ?: return
        overlay.update { it.copy(deleteTarget = null) }
        statsCache.remove(target.workEnv.id)
        viewModelScope.launch { workEnvRepo.delete(target.workEnv.id) }
    }
}
