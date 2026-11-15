package com.mine.minechat.feature.workenv

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.LinuxEnvRepository
import com.mine.minechat.core.domain.repository.WorkEnvFileRepository
import com.mine.minechat.core.domain.repository.WorkEnvRepository
import com.mine.minechat.core.model.WorkEnv
import com.mine.minechat.core.model.WorkEnvFileEntry
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.feature.workenv.component.WorkEnvImportFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 导出建议文件名的兜底（名称空白时用）
private const val EXPORT_FALLBACK_NAME = "workenv"

// 预期内失败日志标签（导出写入第二段）
private const val TAG = "WorkEnvDetail"

// 工作环境详情页 ViewModel：装载与页签/改名/导出收口；文件面委托 WorkEnvBrowseController、
// 容器面委托 WorkEnvContainerController、拓展面委托 WorkEnvExtensionController。
// 改名防抖落库，切页签先 saveNow。
class WorkEnvDetailViewModel(
    private val workEnvRepo: WorkEnvRepository,
    private val fileRepo: WorkEnvFileRepository,
    private val linuxEnvRepo: LinuxEnvRepository,
) : ViewModel() {
    private val _uiState = MutableStateFlow(WorkEnvDetailUiState())
    val uiState: StateFlow<WorkEnvDetailUiState> = _uiState.asStateFlow()

    private val nameController = WorkEnvNameController(
        envId = { _uiState.value.envId },
        name = { _uiState.value.name },
        repo = workEnvRepo,
        scope = viewModelScope,
    )

    // ---- 文件面（逻辑在 controller，VM 只转发）----

    private val browseController = WorkEnvBrowseController(
        fileRepo = fileRepo,
        scope = viewModelScope,
        state = { _uiState.value },
        update = { transform -> _uiState.update(transform) },
    )

    // 导出字节暂存 VM 字段（不进 Screen remember）：SAF 是独立 Activity，宿主可能销毁重建。
    private var pendingExportBytes: ByteArray? = null

    private var seeded = false

    // 首帧兜底：列表页快照随路由送入、组合期一次种进（幂等）——转场首帧即终态；
    // 文件列表/统计/容器态/能力档案由 load() 到场补真值。
    fun seed(env: WorkEnv) {
        if (seeded || _uiState.value.envId.isNotBlank()) return
        seeded = true
        _uiState.update { it.copy(envId = env.id, name = env.name, createdAt = env.createdAt) }
    }

    fun load(envId: String) {
        viewModelScope.launch {
            val env = workEnvRepo.getById(envId) ?: return@launch
            val cwd = workEnvRepo.projectCwd(envId)
            _uiState.update {
                it.copy(
                    envId = env.id, name = env.name, createdAt = env.createdAt,
                    projectDirectory = env.projectDirectory,
                    projectAvailable = cwd != null,
                    currentPath = cwd?.removePrefix("/") ?: it.currentPath,
                )
            }
            browseController.refreshDir()
            browseController.refreshStats()
        }        // M6 工作区拓展：meta 四字段载入；系统授权状态由页面回填
        extensionController.load(envId)
        // 容器面：本区容器状态流 + 落盘路径（一区一容器）
        viewModelScope.launch {
            _uiState.update { it.copy(containerPath = linuxEnvRepo.containerPath(envId)) }
            linuxEnvRepo.status.collect { latest ->
                _uiState.update {
                    it.copy(
                        containerStatus = latest[envId] ?: linuxEnvRepo.statusOf(envId),
                        containerPath = linuxEnvRepo.containerPath(envId),
                    )
                }
            }
        }
        // 后台安装失败文本（受理即返回，失败只能经此通道回到页面）
        viewModelScope.launch {
            linuxEnvRepo.installFailures.collect { failures ->
                failures[envId]?.let { text ->
                    _uiState.update { it.copy(errorText = null, containerError = text) }
                    linuxEnvRepo.clearInstallFailure(envId)
                }
            }
        }
        // 能力档案独立取：Probe 真 exec 不拖页面首帧，到货即补。
        viewModelScope.launch {
            val capability = fileRepo.capabilities()
            _uiState.update { it.copy(capability = capability) }
        }
    }

    fun onTabSelect(tab: Int) {
        nameController.saveNow()
        _uiState.update { it.copy(tab = tab) }
        // 切到文件页签时重列一次：AI/容器可能刚写过文件
        if (tab == 1) viewModelScope.launch { browseController.refreshDir() }
    }

    fun onNameChange(name: String) {
        _uiState.update { it.copy(name = name) }
        nameController.schedule()
    }

    // ---- 文件面转发 ----

    fun onEntryClick(entry: WorkEnvFileEntry) = browseController.onEntryClick(entry)

    fun onBreadcrumbClick(index: Int) = browseController.onBreadcrumbClick(index)

    fun onNavigateUp() = browseController.onNavigateUp()

    fun onCreateEntry(name: String, isDirectory: Boolean) =
        browseController.onCreateEntry(name, isDirectory)

    fun onOpenExternallyConsumed() = browseController.onOpenExternallyConsumed()

    suspend fun exportForExternalOpen(relPath: String, dest: java.io.File): Boolean =
        browseController.exportForExternalOpen(relPath, dest)

    fun onDeleteFileRequest(entry: WorkEnvFileEntry) = browseController.onDeleteFileRequest(entry)

    fun onDeleteFileConfirm() = browseController.onDeleteFileConfirm()

    internal fun onImportFiles(files: List<WorkEnvImportFile>, onResult: (ok: Int, fail: Int) -> Unit) =
        browseController.onImportFiles(files, onResult)

    // 关闭当前弹层（预览/删除确认/安装弹窗，统一清空）。
    fun onDialogDismiss() {
        _uiState.update {
            it.copy(
                preview = null,
                deleteFileTarget = null,
                showInstallDialog = false,
            )
        }
    }

    // ---- 容器动作委托 WorkEnvContainerController ----

    private val containerController by lazy {
        WorkEnvContainerController(
            linuxEnvRepo = linuxEnvRepo,
            scope = viewModelScope,
            state = { _uiState.value },
            update = { transform -> _uiState.update(transform) },
        )
    }

    fun onInstallClick() = containerController.onInstallClick()
    fun onInstallUrlChange(url: String) = containerController.onInstallUrlChange(url)
    fun onInstallConfirm() = containerController.onInstallConfirm()
    fun onReinstallClick() = containerController.onReinstallClick()
    fun onUninstallContainer() = containerController.onUninstallContainer()
    fun onContainerErrorShown() = containerController.onContainerErrorShown()
    // snackbar 已消费 errorText，清空防重放。
    fun onErrorShown() {
        _uiState.update { it.copy(errorText = null) }
    }

    // ---- 导出两段式（SAF 字节暂存住 VM）----

    // 两段式导出第一段：压 zip 字节暂存，回调建议文件名（null = 失败）。
    fun onExportClick(onReady: (String?) -> Unit) {
        viewModelScope.launch {
            val state = _uiState.value
            val bytes = fileRepo.exportZip(state.envId)
            if (bytes == null) {
                onReady(null)
            } else {
                pendingExportBytes = bytes
                val base = state.name.trim().ifBlank { EXPORT_FALLBACK_NAME }
                onReady("$base.zip")
            }
        }
    }

    // 两段式导出第二段：写入 SAF Uri，取走即清防重复写；失败各留一行日志。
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

    // ---- 工作区拓展（逻辑在 controller，VM 只转发）----

    private val extensionController = WorkEnvExtensionController(
        envId = { _uiState.value.envId },
        state = { _uiState.value },
        update = { block -> _uiState.update(block) },
        repo = workEnvRepo,
        scope = viewModelScope,
    )

    fun onAllFilesPermissionState(granted: Boolean) {
        extensionController.onPermissionState(granted)
        val id = _uiState.value.envId
        if (id.isNotBlank()) viewModelScope.launch {
            val available = workEnvRepo.projectCwd(id) != null
            _uiState.update { it.copy(projectAvailable = available) }
        }
    }

    fun onExtensionGlobalChange(enabled: Boolean) = extensionController.onGlobalChange(enabled)

    fun onExtensionNativeShellChange(enabled: Boolean) = extensionController.onNativeShellChange(enabled)

    fun onExtensionDirectoryPicked(treeUri: String, path: String?) =
        extensionController.onDirectoryPicked(treeUri, path)

    fun onExtensionDirectoryClear() = extensionController.onDirectoryClear()

    fun onProjectDirectoryPicked(directory: String?) {
        if (directory == null) {
            _uiState.update { it.copy(errorText = R.string.workenv_project_pick_failed) }
        } else changeProjectDirectory(directory)
    }

    fun onProjectDirectoryReset() = changeProjectDirectory(null)

    private fun changeProjectDirectory(directory: String?) {
        val id = _uiState.value.envId
        viewModelScope.launch {
            if (!workEnvRepo.setProjectDirectory(id, directory)) {
                _uiState.update { it.copy(errorText = R.string.workenv_project_pick_failed) }
                return@launch
            }
            val workspace = workEnvRepo.getById(id) ?: return@launch
            _uiState.update {
                it.copy(projectDirectory = workspace.projectDirectory, projectAvailable = true, currentPath = "workspace")
            }
            browseController.refreshDir()
        }
    }
}
