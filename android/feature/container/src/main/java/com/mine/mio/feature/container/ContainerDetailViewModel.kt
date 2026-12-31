package com.mine.mio.feature.container

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.repository.ContainerRuntimeRepository
import com.mine.mio.core.domain.repository.ContainerFileRepository
import com.mine.mio.core.domain.repository.ContainerRepository
import com.mine.mio.core.model.ContainerRuntimeStatus
import com.mine.mio.core.model.Container
import com.mine.mio.core.model.ContainerFileEntry
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.feature.container.component.ContainerImportFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val EXPORT_FALLBACK_NAME = "container"
private const val TAG = "ContainerDetail"

// 工作环境详情页 ViewModel：管理单个独立容器工具链环境（名称、容器装卸/重装、以及该容器自身内部文件浏览）。
class ContainerDetailViewModel(
    private val containerRepo: ContainerRepository,
    private val fileRepo: ContainerFileRepository,
    private val containerRuntimeRepo: ContainerRuntimeRepository? = null,
    private val serverNodes: ServerNodesController? = null,
) : ViewModel() {
    private val boundNodeId: String? = serverNodes?.activeState?.value?.activeNodeId

    private fun isBoundNodeActive(): Boolean {
        val current = serverNodes?.activeState?.value ?: return true
        return (boundNodeId == null || current.activeNodeId == boundNodeId) &&
            current.hasCapability("linux_container")
    }

    private val _uiState = MutableStateFlow(ContainerDetailUiState())
    val uiState: StateFlow<ContainerDetailUiState> = _uiState.asStateFlow()

    private val nameController = ContainerNameController(
        envId = { _uiState.value.envId },
        name = { _uiState.value.name },
        repo = containerRepo,
        scope = viewModelScope,
        isNodeActive = ::isBoundNodeActive,
    )

    private val browseController = ContainerBrowseController(
        fileRepo = fileRepo,
        scope = viewModelScope,
        state = { _uiState.value },
        update = { transform -> _uiState.update(transform) },
        isNodeActive = ::isBoundNodeActive,
    )

    private val containerController = ContainerRuntimeController(
        containerRuntimeRepo = containerRuntimeRepo,
        scope = viewModelScope,
        state = { _uiState.value },
        update = { transform -> _uiState.update(transform) },
        onContainerChanged = {
            browseController.refreshDir()
            browseController.refreshStats()
        },
        isNodeActive = ::isBoundNodeActive,
    )

    private val _exporting = MutableStateFlow(false)
    val exporting: StateFlow<Boolean> = _exporting.asStateFlow()

    private var pendingExportBytes: ByteArray? = null
    private var seeded = false
    private var loadJob: Job? = null
    private var capabilitiesJob: Job? = null
    private var observeContainerJob: Job? = null
    private var observeFailuresJob: Job? = null

    fun seed(env: Container) {
        if (seeded || _uiState.value.envId.isNotBlank()) return
        seeded = true
        _uiState.update {
            it.copy(
                envId = env.id,
                name = env.name,
                createdAt = env.createdAt,
            )
        }
    }

    fun load(envId: String) {
        if (!isBoundNodeActive()) return
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val env = try {
                containerRepo.getById(envId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "加载工作环境失败: envId=$envId", e)
                null
            } ?: return@launch
            if (!isBoundNodeActive()) return@launch
            val status = containerRuntimeRepo?.statusOf(env.id) ?: ContainerRuntimeStatus.NotInstalled
            val path = containerRuntimeRepo?.containerPath(env.id).orEmpty()
            _uiState.update {
                it.copy(
                    envId = env.id,
                    name = env.name,
                    createdAt = env.createdAt,
                    containerStatus = status,
                    containerPath = path,
                )
            }
            observeContainer(env.id)
            browseController.refreshDir()
            browseController.refreshStats()
        }
        capabilitiesJob?.cancel()
        capabilitiesJob = viewModelScope.launch {
            val capability = try {
                fileRepo.capabilities()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "加载工作环境能力档案失败", e)
                null
            } ?: return@launch
            if (!isBoundNodeActive()) return@launch
            _uiState.update { it.copy(capability = capability) }
        }
    }

    private fun observeContainer(envId: String) {
        val repo = containerRuntimeRepo ?: return
        observeContainerJob?.cancel()
        observeFailuresJob?.cancel()
        observeContainerJob = viewModelScope.launch {
            var wasReady = _uiState.value.containerReady
            repo.status
                .catch { e -> MineLog.w(TAG, "观察容器状态流失败: envId=$envId", e) }
                .collect { latest ->
                    if (!isBoundNodeActive()) return@collect
                    val status = latest[envId] ?: repo.statusOf(envId)
                    val nowReady = status is ContainerRuntimeStatus.Installed
                    _uiState.update {
                        it.copy(
                            containerStatus = status,
                            containerPath = repo.containerPath(envId),
                        )
                    }
                    if (nowReady != wasReady) {
                        wasReady = nowReady
                        browseController.refreshDir()
                        browseController.refreshStats()
                    }
                }
        }
        observeFailuresJob = viewModelScope.launch {
            repo.installFailures
                .catch { e -> MineLog.w(TAG, "观察容器安装失败流失败: envId=$envId", e) }
                .collect { failures ->
                    if (!isBoundNodeActive()) return@collect
                    val text = failures[envId]
                    if (text != null) {
                        _uiState.update { it.copy(containerError = text) }
                        try {
                            repo.clearInstallFailure(envId)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            MineLog.w(TAG, "清理容器安装失败记录异常: envId=$envId", e)
                        }
                    }
                }
        }
    }

    fun onTabSelect(tab: Int) {
        nameController.saveNow()
        _uiState.update { it.copy(tab = tab) }
        if (tab == 1) viewModelScope.launch { browseController.refreshDir() }
    }

    fun onNameChange(name: String) {
        _uiState.update { it.copy(name = name) }
        nameController.schedule()
    }

    fun onInstallClick() = containerController.onInstallClick()
    fun onInstallUrlChange(url: String) = containerController.onInstallUrlChange(url)
    fun onInstallConfirm() = containerController.onInstallConfirm()
    fun onReinstallClick() = containerController.onReinstallClick()
    fun onUninstallContainer() = containerController.onUninstallContainer()

    fun onEntryClick(entry: ContainerFileEntry) = browseController.onEntryClick(entry)
    fun onBreadcrumbClick(index: Int) = browseController.onBreadcrumbClick(index)
    fun onNavigateUp() = browseController.onNavigateUp()

    fun onSystemBack(): Boolean {
        val current = _uiState.value
        if (current.tab != 1) return false
        if (!current.atContainerRoot) onNavigateUp() else onTabSelect(0)
        return true
    }

    fun onCreateEntry(name: String, isDirectory: Boolean) =
        browseController.onCreateEntry(name, isDirectory)

    fun onOpenExternallyConsumed() = browseController.onOpenExternallyConsumed()

    suspend fun exportForExternalOpen(relPath: String, dest: java.io.File): Boolean =
        browseController.exportForExternalOpen(relPath, dest)

    fun onDeleteFileRequest(entry: ContainerFileEntry) = browseController.onDeleteFileRequest(entry)
    fun onDeleteFileConfirm() = browseController.onDeleteFileConfirm()

    internal fun onImportFiles(files: List<ContainerImportFile>, onResult: (ok: Int, fail: Int) -> Unit) =
        browseController.onImportFiles(files, onResult)

    fun onDialogDismiss() {
        _uiState.update {
            it.copy(
                preview = null,
                deleteFileTarget = null,
                showInstallDialog = false,
            )
        }
    }

    fun onErrorShown() {
        _uiState.update { it.copy(errorText = null) }
    }

    fun onExportClick(onReady: (String?) -> Unit) {
        if (!isBoundNodeActive()) {
            onReady(null)
            return
        }
        if (!_exporting.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                val state = _uiState.value
                val bytes = try {
                    fileRepo.exportZip(state.envId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w(TAG, "导出工作环境 zip 失败: envId=${state.envId}", e)
                    null
                }
                if (!isBoundNodeActive() || bytes == null) {
                    onReady(null)
                } else {
                    pendingExportBytes = bytes
                    val base = state.name.trim().ifBlank { EXPORT_FALLBACK_NAME }
                    onReady("$base.zip")
                }
            } finally {
                _exporting.value = false
            }
        }
    }

    fun writePendingExport(resolver: ContentResolver, uri: Uri): Boolean {
        val bytes = pendingExportBytes ?: return false
        pendingExportBytes = null
        val stream = runCatching { resolver.openOutputStream(uri) }
            .onFailure { MineLog.w(TAG, "导出写入失败：打开输出流异常，uri=$uri", it) }
            .getOrNull()
        if (stream == null) {
            MineLog.w(TAG, "导出写入失败：openOutputStream 返回 null（无权限/源已失效），uri=$uri")
            return false
        }
        return runCatching { stream.use { it.write(bytes) } }
            .onFailure { MineLog.w(TAG, "导出写入失败：写字节异常，uri=$uri", it) }
            .isSuccess
    }
}
