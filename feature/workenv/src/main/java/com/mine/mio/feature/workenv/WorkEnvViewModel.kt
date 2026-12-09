package com.mine.mio.feature.workenv

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.LinuxEnvRepository
import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.repository.WorkEnvFileRepository
import com.mine.mio.core.domain.repository.WorkEnvRepository
import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoots
import com.mine.mio.core.model.LinuxEnvStatus
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.core.model.WorkEnvStats
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 弹窗与全局容器的瞬时状态（不进列表流）。
private data class ScreenOverlayState(
    val showCreate: Boolean = false,
    val createName: String = "",
    val createHostPath: String = "",
    val createError: String? = null,
    val showDirectoryPicker: Boolean = false,
    val directoryRoots: HostDirectoryRoots = HostDirectoryRoots(),
    val directoryListing: HostDirectoryListing? = null,
    val directoryLoading: Boolean = false,
    val deleteTarget: WorkEnvSummary? = null,
    val supportsContainer: Boolean = false,
    val containerStatus: LinuxEnvStatus = LinuxEnvStatus.NotInstalled,
    val containerPath: String = "",
    val containerBusy: Boolean = false,
    val containerError: String? = null,
    val showInstallDialog: Boolean = false,
    val installUrl: String = "",
    val installIsReinstall: Boolean = false,
)

// 工作环境列表页 ViewModel：列表 × 体量快照合并 + Android 全局共享容器工具链 + 宿主机目录选择创建。
@OptIn(ExperimentalCoroutinesApi::class)
class WorkEnvViewModel(
    private val workEnvRepo: WorkEnvRepository,
    private val fileRepo: WorkEnvFileRepository,
    private val linuxEnvRepo: LinuxEnvRepository? = null,
    private val memoryRepo: MemoryRepository? = null,
) : ViewModel() {

    private val overlay = MutableStateFlow(ScreenOverlayState())
    private val statsCache = mutableMapOf<String, WorkEnvStats>()
    private val loadedStats = MutableStateFlow<Map<String, WorkEnvStats>>(emptyMap())
    private val requested = mutableSetOf<String>()

    private val summaries: StateFlow<List<WorkEnvSummary>?> = workEnvRepo.workEnvs.flatMapLatest { envs ->
        if (envs.isEmpty()) {
            flowOf(emptyList())
        } else {
            combine(flowOf(envs), loadedStats) { list, stats ->
                list.map { env ->
                    val cached = stats[env.id] ?: statsCache[env.id]
                    WorkEnvSummary(env, cached ?: WorkEnvStats(0, 0L), statsLoaded = cached != null)
                }
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val uiState: StateFlow<WorkEnvUiState> = combine(summaries, overlay) { list, o ->
        WorkEnvUiState(
            summaries = list.orEmpty(),
            loaded = list != null,
            showCreateDialog = o.showCreate,
            createName = o.createName,
            createHostPath = o.createHostPath,
            createError = o.createError,
            showDirectoryPicker = o.showDirectoryPicker,
            directoryRoots = o.directoryRoots,
            directoryListing = o.directoryListing,
            directoryLoading = o.directoryLoading,
            deleteTarget = o.deleteTarget,
            supportsContainer = o.supportsContainer,
            containerStatus = o.containerStatus,
            containerPath = o.containerPath,
            containerBusy = o.containerBusy,
            containerError = o.containerError,
            showInstallDialog = o.showInstallDialog,
            installUrl = o.installUrl,
            installIsReinstall = o.installIsReinstall,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WorkEnvUiState(loaded = false))

    private fun overlayAsUiState(o: ScreenOverlayState = overlay.value): WorkEnvUiState =
        WorkEnvUiState(
            supportsContainer = o.supportsContainer,
            containerStatus = o.containerStatus,
            containerPath = o.containerPath,
            containerBusy = o.containerBusy,
            containerError = o.containerError,
            showInstallDialog = o.showInstallDialog,
            installUrl = o.installUrl,
            installIsReinstall = o.installIsReinstall,
        )

    private val containerController = WorkEnvContainerController(
        linuxEnvRepo = linuxEnvRepo,
        scope = viewModelScope,
        state = { overlayAsUiState() },
        update = { transform ->
            overlay.update { current ->
                val next = transform(overlayAsUiState(current))
                current.copy(
                    containerBusy = next.containerBusy,
                    containerError = next.containerError,
                    showInstallDialog = next.showInstallDialog,
                    installUrl = next.installUrl,
                    installIsReinstall = next.installIsReinstall,
                )
            }
        },
    )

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
            val capability = runCatching { fileRepo.capabilities() }.getOrNull()
            val supports = capability?.supportsContainer ?: false
            overlay.update { it.copy(supportsContainer = supports) }
        }
        linuxEnvRepo?.let { repo ->
            val globalId = LinuxEnvRepository.GLOBAL_CONTAINER_ID
            viewModelScope.launch {
                overlay.update { it.copy(containerPath = repo.containerPath(globalId)) }
                repo.status.collect { latest ->
                    val status = latest[globalId] ?: repo.statusOf(globalId)
                    overlay.update {
                        it.copy(
                            containerStatus = status,
                            containerPath = repo.containerPath(globalId),
                        )
                    }
                }
            }
            viewModelScope.launch {
                repo.installFailures.collect { failures ->
                    val text = failures[globalId] ?: failures.values.firstOrNull()
                    if (text != null) {
                        overlay.update { it.copy(containerError = text) }
                        repo.clearInstallFailure(globalId)
                    }
                }
            }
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
        overlay.update {
            it.copy(
                showCreate = true,
                createName = "",
                createHostPath = "",
                createError = null,
                showDirectoryPicker = false,
            )
        }
    }

    fun onCreateNameChange(name: String) {
        overlay.update { it.copy(createName = name, createError = null) }
    }

    fun onOpenDirectoryPicker() {
        overlay.update { it.copy(showDirectoryPicker = true, directoryLoading = true) }
        viewModelScope.launch {
            val roots = runCatching { workEnvRepo.browseRoots("") }.getOrDefault(HostDirectoryRoots())
            val startPath = overlay.value.createHostPath.ifBlank { roots.defaultPath }
            val listing = runCatching { workEnvRepo.listDirectories("", startPath) }.getOrNull()
            overlay.update {
                it.copy(
                    directoryRoots = roots,
                    directoryListing = listing,
                    directoryLoading = false,
                )
            }
        }
    }

    fun onBrowseDirectory(path: String) {
        overlay.update { it.copy(directoryLoading = true) }
        viewModelScope.launch {
            val listing = runCatching { workEnvRepo.listDirectories("", path) }.getOrNull()
            overlay.update { it.copy(directoryListing = listing, directoryLoading = false) }
        }
    }

    fun onSelectCreateHostPath(path: String) {
        overlay.update { current ->
            val autoName = if (current.createName.isBlank() && path.isNotBlank()) {
                path.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\')
            } else {
                current.createName
            }
            current.copy(
                createName = autoName,
                createHostPath = path,
                createError = null,
                showDirectoryPicker = false,
            )
        }
    }

    fun onCloseDirectoryPicker() {
        overlay.update { it.copy(showDirectoryPicker = false) }
    }

    fun onDialogDismiss() {
        overlay.update {
            it.copy(
                showCreate = false,
                createName = "",
                createHostPath = "",
                createError = null,
                showDirectoryPicker = false,
                deleteTarget = null,
                showInstallDialog = false,
            )
        }
    }

    fun onCreateConfirm() {
        val current = overlay.value
        val name = current.createName.trim()
        if (name.isEmpty()) return
        val hostPath = current.createHostPath.trim()
        viewModelScope.launch {
            val result = runCatching {
                if (hostPath.isNotEmpty()) {
                    workEnvRepo.createHost(name = name, hostPath = hostPath, directAccess = true)
                } else {
                    workEnvRepo.create(name)
                }
            }
            if (result.isSuccess) {
                overlay.update {
                    it.copy(showCreate = false, createName = "", createHostPath = "", createError = null)
                }
            } else {
                overlay.update {
                    it.copy(createError = result.exceptionOrNull()?.message ?: "创建工作区失败")
                }
            }
        }
    }

    fun onDeleteRequest(summary: WorkEnvSummary) {
        overlay.update { it.copy(deleteTarget = summary) }
    }

    fun onDeleteConfirm() {
        val target = overlay.value.deleteTarget ?: return
        overlay.update { it.copy(deleteTarget = null) }
        statsCache.remove(target.workEnv.id)
        viewModelScope.launch {
            workEnvRepo.delete(target.workEnv.id)
            runCatching { memoryRepo?.deleteScopeFiles(MemoryScope.workspace(target.workEnv.id)) }
        }
    }

    fun onInstallClick() = containerController.onInstallClick()
    fun onInstallUrlChange(url: String) = containerController.onInstallUrlChange(url)
    fun onInstallConfirm() = containerController.onInstallConfirm()
    fun onReinstallClick() = containerController.onReinstallClick()
    fun onUninstallContainer() = containerController.onUninstallContainer()
}
