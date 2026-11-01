package com.mine.minechat.feature.workenv

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.LinuxEnvRepository
import com.mine.minechat.core.domain.repository.WorkEnvFileRepository
import com.mine.minechat.core.domain.repository.WorkEnvRepository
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

/**
 * 工作环境详情页 ViewModel：目录浏览/预览/导入/导出/改名/删除。
 * 数据流单向：仓库读 → _uiState；页面事件 → onXxx。改名 300ms 防抖落库，
 * 切页签先 saveNow（照 KnowledgeDetailViewModel persist 先例：getById 为事实基、空白回退原名）。
 */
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

    /** 导出字节暂存 VM 字段（不进 Screen remember）：SAF 是独立 Activity，宿主可能销毁重建（照 WorldBook 先例）。 */
    private var pendingExportBytes: ByteArray? = null

    fun load(envId: String) {
        viewModelScope.launch {
            val env = workEnvRepo.getById(envId) ?: return@launch
            _uiState.update {
                it.copy(envId = env.id, name = env.name, createdAt = env.createdAt)
            }
            refreshDir()
            refreshStats()
        }
        // M6 工作区拓展：meta 只有四个 ext 字段；系统授权状态由页面回填（VM 不持有 Context）
        extensionController.load(envId)
        // 容器面（M4 1:1）：本区容器状态流 + 落盘路径（无绑定/无选择——一区一容器）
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
        // 能力档案独立取：进程冷启动后首调触发 Probe 真 exec（数枚进程各 3s 上限），
        // 不许拖住页面首帧；SettingsTab 对 capability=null 以「-」占位，到货即补。
        viewModelScope.launch {
            val capability = fileRepo.capabilities()
            _uiState.update { it.copy(capability = capability) }
        }
    }

    fun onTabSelect(tab: Int) {
        nameController.saveNow()
        _uiState.update { it.copy(tab = tab) }
        // 切到文件页签时重列一次：AI/容器可能刚写过文件，不能拿旧列表冒充实时
        if (tab == 1) viewModelScope.launch { refreshDir() }
    }

    fun onNameChange(name: String) {
        _uiState.update { it.copy(name = name) }
        nameController.schedule()
    }

    /**
     * 条目点击：目录下钻；文件分两路——**文本**进预览弹层；**二进制**（ELF/图片/压缩包）
     * 绝不当文本渲染（旧实现把 ELF 读成乱码塞进单个 `Text` ⇒ 主线程排版爆算、卡死闪退，
     * 2026-10-30 报障 `bin/arch`），改发布 [WorkEnvDetailUiState.pendingOpenFile] 交系统打开。
     * 读取失败 = 一次性提示，不静默。
     */
    /** 二进制文件：发布「请外部打开」事件（导出与 ACTION_VIEW 由 Screen 做，那里才有 Context/cacheDir）。 */
    private fun openBinaryExternally(entry: WorkEnvFileEntry) = _uiState.update {
        it.copy(pendingOpenFile = PendingOpenFile(relPath = entry.relPath, displayName = entry.name))
    }

    /** 外部打开已消费（Screen 拉起后清位）。 */
    fun onOpenExternallyConsumed() = _uiState.update { it.copy(pendingOpenFile = null) }

    /** 把待打开文件原样字节导出到 [dest]（Screen 侧 cacheDir 副本）；返回是否成功。 */
    suspend fun exportForExternalOpen(relPath: String, dest: java.io.File): Boolean =
        fileRepo.exportTo(_uiState.value.envId, relPath, dest)
    fun onEntryClick(entry: WorkEnvFileEntry) {
        if (entry.isDirectory) {
            _uiState.update { it.copy(currentPath = entry.relPath) }
            viewModelScope.launch { refreshDir() }
        } else {
            viewModelScope.launch {
                val text = fileRepo.readText(_uiState.value.envId, entry.relPath)
                if (text == null) {
                    _uiState.update { it.copy(errorText = R.string.workenv_read_failed) }
                    return@launch
                }
                if (text.binary) {
                    openBinaryExternally(entry)
                    return@launch
                }
                _uiState.update {
                    it.copy(
                        preview = WorkEnvPreview(
                            fileName = entry.name,
                            text = text.text,
                            truncated = text.truncated,
                            totalBytes = text.totalBytes,
                        ),
                    )
                }
            }
        }
    }

    /** 面包屑点击：index = -1 回根，否则回到第 index 段对应目录。 */
    fun onBreadcrumbClick(index: Int) {
        val breadcrumb = _uiState.value.breadcrumb
        val path = if (index < 0) "" else breadcrumb.take(index + 1).joinToString("/")
        _uiState.update { it.copy(currentPath = path) }
        viewModelScope.launch { refreshDir() }
    }

    /** 关闭当前弹层（预览 / 删文件确认 / 删工作区确认 / 容器安装弹窗，统一清空）。 */
    fun onDialogDismiss() {
        _uiState.update {
            it.copy(
                preview = null,
                deleteFileTarget = null,
                showDeleteEnvDialog = false,
                showInstallDialog = false,
            )
        }
    }

    // ---- 容器（M4 1:1）委托给 WorkEnvContainerController，见该件 ----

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
    /** snackbar 已消费 [WorkEnvDetailUiState.errorText]，清空防重放。 */
    fun onErrorShown() {
        _uiState.update { it.copy(errorText = null) }
    }

    fun onDeleteFileRequest(entry: WorkEnvFileEntry) {
        _uiState.update { it.copy(deleteFileTarget = entry) }
    }

    fun onDeleteFileConfirm() {
        val target = _uiState.value.deleteFileTarget ?: return
        _uiState.update { it.copy(deleteFileTarget = null) }
        viewModelScope.launch {
            val deleted = fileRepo.delete(_uiState.value.envId, target.relPath)
            if (!deleted) _uiState.update { it.copy(errorText = R.string.workenv_delete_failed) }
            refreshDir()
            refreshStats()
        }
    }

    /** SAF 多选导入到当前目录：逐文件落位（同名自动 (1) 后缀在仓库内），结果计数回调给 Screen 发 snackbar。 */
    internal fun onImportFiles(files: List<WorkEnvImportFile>, onResult: (ok: Int, fail: Int) -> Unit) {
        viewModelScope.launch {
            val state = _uiState.value
            var ok = 0
            files.forEach { file ->
                val landed = fileRepo.importFile(state.envId, state.currentPath, file.name, file.bytes)
                if (landed != null) ok++
            }
            refreshDir()
            refreshStats()
            onResult(ok, files.size - ok)
        }
    }

    /** 两段式导出第一段：压 zip 字节暂存，回调建议文件名（null = 工作区不存在或超 20MB 上限）。 */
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

    /** 两段式导出第二段：写入 SAF Uri，取走即清（take-and-clear，防重复写）；三处失败各留一行日志。 */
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

    fun onDeleteEnvRequest() {
        _uiState.update { it.copy(showDeleteEnvDialog = true) }
    }

    /** 删整区后回调 onDone（Screen 传 onBack 退页；绑定它的助手由工具侧报「已删除，请重新绑定」）。 */
    fun onDeleteEnvConfirm(onDone: () -> Unit) {
        _uiState.update { it.copy(showDeleteEnvDialog = false) }
        viewModelScope.launch {
            workEnvRepo.delete(_uiState.value.envId)
            onDone()
        }
    }

    /** 刷新当前目录：失败（工作区不存在/IO 错）落空列表 + 一次性提示，不伪装成「空目录」。 */
    private suspend fun refreshDir() {
        val state = _uiState.value
        val entries = fileRepo.listDir(state.envId, state.currentPath)
        _uiState.update {
            if (entries == null) {
                it.copy(entries = emptyList(), errorText = R.string.workenv_list_failed)
            } else {
                it.copy(entries = entries)
            }
        }
    }

    private suspend fun refreshStats() {
        val stats = fileRepo.stats(_uiState.value.envId)
        _uiState.update { it.copy(stats = stats) }
    }

    private val extensionController = WorkEnvExtensionController(
        envId = { _uiState.value.envId },
        state = { _uiState.value },
        update = { block -> _uiState.update(block) },
        repo = workEnvRepo,
        scope = viewModelScope,
    )

    // ---- M6 工作区拓展（逻辑在 controller，VM 只转发）----

    fun onAllFilesPermissionState(granted: Boolean) = extensionController.onPermissionState(granted)

    fun onExtensionGlobalChange(enabled: Boolean) = extensionController.onGlobalChange(enabled)

    fun onExtensionNativeShellChange(enabled: Boolean) = extensionController.onNativeShellChange(enabled)

    fun onExtensionDirectoryPicked(treeUri: String, path: String?) =
        extensionController.onDirectoryPicked(treeUri, path)

    fun onExtensionDirectoryClear() = extensionController.onDirectoryClear()
}
