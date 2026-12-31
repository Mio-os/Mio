package com.mine.mio.feature.container

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.remote.ActiveServerStatus
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.repository.ContainerRuntimeRepository
import com.mine.mio.core.domain.repository.ContainerFileRepository
import com.mine.mio.core.domain.repository.ContainerRepository
import com.mine.mio.core.model.ContainerRuntimeStatus
import com.mine.mio.core.model.Container
import com.mine.mio.core.model.ContainerStats
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 弹窗瞬时状态（不进列表流）。
private data class ScreenOverlayState(
    val supportsContainer: Boolean = false,
    val showCreate: Boolean = false,
    val createName: String = "",
    val deleteTarget: ContainerSummary? = null,
)

// 工作环境列表页 ViewModel：管理多个独立容器/工具链环境（与工作区目录解耦）。
@OptIn(ExperimentalCoroutinesApi::class)
class ContainerViewModel(
    private val containerRepo: ContainerRepository,
    private val fileRepo: ContainerFileRepository,
    private val containerRuntimeRepo: ContainerRuntimeRepository? = null,
    private val serverNodes: ServerNodesController? = null,
) : ViewModel() {

    private val overlay = MutableStateFlow(ScreenOverlayState())
    private val statsCache = mutableMapOf<String, ContainerStats>()
    private val loadedStats = MutableStateFlow<Map<String, ContainerStats>>(emptyMap())
    private val requested = mutableSetOf<String>()
    private val statsJobs = mutableMapOf<String, Job>()
    private var capabilitiesJob: Job? = null
    private var nodeGeneration = 0L

    private val _events = MutableSharedFlow<AppSnackbarNotice>(extraBufferCapacity = 4)
    val events: SharedFlow<AppSnackbarNotice> = _events.asSharedFlow()

    private val containerStatuses = containerRuntimeRepo?.status
        ?.catch { e ->
            MineLog.w(TAG, "观察容器状态流失败", e)
            emit(emptyMap())
        }
        ?.onStart { emit(emptyMap()) }
        ?: flowOf(emptyMap())

    private val nodeHasContainerFlow: Flow<Boolean> = serverNodes?.activeState
        ?.map { it.hasCapability(CAP_LINUX_CONTAINER) }
        ?.distinctUntilChanged()
        ?.catch { e ->
            MineLog.w(TAG, "观察节点容器能力失败", e)
            emit(false)
        }
        ?: flowOf(true)

    private val summaries: StateFlow<List<ContainerSummary>?> = nodeHasContainerFlow
        .flatMapLatest { hasContainer ->
            if (!hasContainer) {
                flowOf(emptyList())
            } else {
                containerRepo.containers
                    .catch { e ->
                        MineLog.w(TAG, "观察容器列表流失败", e)
                        emit(emptyList())
                    }
                    .flatMapLatest { envs ->
                        if (envs.isEmpty()) {
                            flowOf(emptyList())
                        } else {
                            combine(flowOf(envs), loadedStats, containerStatuses) { list, stats, statuses ->
                                list.map { env ->
                                    val cached = stats[env.id] ?: statsCache[env.id]
                                    val status = statuses[env.id] ?: containerRuntimeRepo?.statusOf(env.id) ?: ContainerRuntimeStatus.NotInstalled
                                    ContainerSummary(
                                        container = env,
                                        stats = cached ?: ContainerStats(0, 0L),
                                        statsLoaded = cached != null,
                                        containerStatus = status,
                                    )
                                }
                            }
                        }
                    }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val uiState: StateFlow<ContainerUiState> = combine(summaries, overlay) { list, o ->
        ContainerUiState(
            summaries = list.orEmpty(),
            loaded = list != null,
            supportsContainer = o.supportsContainer,
            showCreateDialog = o.showCreate,
            createName = o.createName,
            deleteTarget = o.deleteTarget,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ContainerUiState(loaded = false))

    init {
        val nodeStateFlow = serverNodes?.activeState
            ?.map { Triple(it.activeNodeId, it.status, it.hasCapability(CAP_LINUX_CONTAINER)) }
            ?.distinctUntilChanged()
            ?.catch { e ->
                MineLog.w(TAG, "观察节点切换流失败", e)
                emit(Triple("", ActiveServerStatus.ERROR, false))
            }
            ?: flowOf(Triple("", ActiveServerStatus.LOCAL, true))
        viewModelScope.launch {
            nodeStateFlow.collectLatest { (_, status, hasContainer) ->
                resetForNodeSwitch(fetchCapabilities = status != ActiveServerStatus.CONNECTING && hasContainer)
                if (status == ActiveServerStatus.CONNECTING || !hasContainer) return@collectLatest
                containerRepo.containers
                    .catch { e -> MineLog.w(TAG, "订阅容器统计驱动流失败", e) }
                    .collect { envs -> fetchMissingStats(envs) }
            }
        }
    }

    private fun fetchMissingStats(envs: List<Container>) {
        val gen = nodeGeneration
        envs.forEach { env ->
            if (env.id in requested || statsCache.containsKey(env.id)) return@forEach
            requested += env.id
            statsJobs.remove(env.id)?.cancel()
            val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
                val self = coroutineContext[Job]
                val stats = try {
                    fileRepo.stats(env.id)
                } catch (e: CancellationException) {
                    if (gen == nodeGeneration && statsJobs[env.id] === self) {
                        requested -= env.id
                        statsJobs.remove(env.id)
                    }
                    throw e
                } catch (e: Exception) {
                    MineLog.w(TAG, "拉取工作环境统计失败: envId=${env.id}", e)
                    null
                }
                if (gen != nodeGeneration || statsJobs[env.id] !== self) return@launch
                if (stats != null) {
                    statsCache[env.id] = stats
                    loadedStats.update { it + (env.id to stats) }
                } else {
                    requested -= env.id
                }
                statsJobs.remove(env.id)
            }
            statsJobs[env.id] = job
            job.start()
        }
    }

    private fun refreshCapabilities() {
        val gen = nodeGeneration
        capabilitiesJob?.cancel()
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext[Job]
            val supports = try {
                fileRepo.capabilities().supportsContainer
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "探测工作环境容器能力失败", e)
                false
            }
            if (gen != nodeGeneration || capabilitiesJob !== self) return@launch
            overlay.update { it.copy(supportsContainer = supports) }
        }
        capabilitiesJob = job
        job.start()
    }

    private fun resetForNodeSwitch(fetchCapabilities: Boolean) {
        nodeGeneration++
        capabilitiesJob?.cancel()
        capabilitiesJob = null
        statsJobs.values.forEach { it.cancel() }
        statsJobs.clear()
        statsCache.clear()
        requested.clear()
        loadedStats.value = emptyMap()
        overlay.update {
            it.copy(
                supportsContainer = false,
                showCreate = false,
                createName = "",
                deleteTarget = null,
            )
        }
        if (fetchCapabilities) refreshCapabilities()
    }

    fun refreshStats(envId: String) {
        val gen = nodeGeneration
        statsJobs.remove(envId)?.cancel()
        statsCache.remove(envId)
        requested -= envId
        requested += envId
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext[Job]
            val stats = try {
                fileRepo.stats(envId)
            } catch (e: CancellationException) {
                if (gen == nodeGeneration && statsJobs[envId] === self) {
                    requested -= envId
                    statsJobs.remove(envId)
                }
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "刷新工作环境统计失败: envId=$envId", e)
                null
            }
            if (gen != nodeGeneration || statsJobs[envId] !== self) return@launch
            if (stats != null) {
                statsCache[envId] = stats
                loadedStats.update { it + (envId to stats) }
            } else {
                requested -= envId
            }
            statsJobs.remove(envId)
        }
        statsJobs[envId] = job
        job.start()
    }

    fun onCreateClick() {
        if (!overlay.value.supportsContainer) return
        overlay.update { it.copy(showCreate = true, createName = "") }
    }

    fun onCreateNameChange(name: String) {
        overlay.update { it.copy(createName = name) }
    }

    fun onDialogDismiss() {
        overlay.update { it.copy(showCreate = false, createName = "", deleteTarget = null) }
    }

    fun onCreateConfirm() {
        if (!overlay.value.supportsContainer) {
            overlay.update { it.copy(showCreate = false, createName = "") }
            return
        }
        val name = overlay.value.createName.trim()
        if (name.isEmpty()) return
        overlay.update { it.copy(showCreate = false, createName = "") }
        viewModelScope.launch {
            try {
                containerRepo.create(name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "创建容器失败: name=$name", e)
                val detail = e.message?.trim().orEmpty()
                _events.tryEmit(AppSnackbarNotice(if (detail.isNotEmpty()) "创建失败：$detail" else "创建容器失败，请重试", AppSnackbarType.Error))
            }
        }
    }

    fun onDeleteRequest(summary: ContainerSummary) {
        overlay.update { it.copy(deleteTarget = summary) }
    }

    fun onDeleteConfirm() {
        val target = overlay.value.deleteTarget ?: return
        val id = target.container.id
        overlay.update { it.copy(deleteTarget = null) }
        statsJobs.remove(id)?.cancel()
        statsCache.remove(id)
        requested -= id
        loadedStats.update { it - id }
        viewModelScope.launch {
            try {
                containerRepo.delete(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "删除容器失败: envId=$id", e)
                val detail = e.message?.trim().orEmpty()
                _events.tryEmit(AppSnackbarNotice(if (detail.isNotEmpty()) "删除失败：$detail" else "删除容器失败，请重试", AppSnackbarType.Error))
            }
        }
    }

    private companion object {
        const val TAG = "ContainerViewModel"
        const val CAP_LINUX_CONTAINER = "linux_container"
    }
}
