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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 名称落库防抖（照 KnowledgeDetailViewModel 先例）
private const val SAVE_DEBOUNCE_MS = 300L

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

    private var saveJob: Job? = null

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
        // 容器绑定面（M3-D6）：绑定 id 现取 + 登记表流持续投影（候选行与悬空判定数据源）
        viewModelScope.launch {
            val rootfsId = workEnvRepo.getRootfsId(envId) ?: ""
            _uiState.update { it.copy(rootfsId = rootfsId) }
        }
        viewModelScope.launch {
            linuxEnvRepo.containers.collect { latest ->
                _uiState.update { it.copy(containers = latest) }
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
        saveNow()
        _uiState.update { it.copy(tab = tab) }
    }

    fun onNameChange(name: String) {
        _uiState.update { it.copy(name = name) }
        scheduleSave()
    }

    /** 条目点击：目录下钻刷新列表；文件读文本进预览弹层（512K 截断，truncated 由 sheet 提示）。
     *  读取失败（被删/超上限/IO 错）= 一次性提示，不静默无反应。 */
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
                _uiState.update {
                    it.copy(preview = WorkEnvPreview(entry.name, text.text, text.truncated, text.totalBytes))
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

    /** 关闭当前弹层（预览 / 删文件确认 / 删工作区确认 / 容器绑定选择器四者互斥，统一清空）。 */
    fun onDialogDismiss() {
        _uiState.update {
            it.copy(preview = null, deleteFileTarget = null, showDeleteEnvDialog = false, showBindDialog = false)
        }
    }

    // ---- 容器绑定（M3-D6）----

    fun onRootfsBindClick() {
        _uiState.update { it.copy(showBindDialog = true) }
    }

    /** 选中即生效并关闭：`''` = 跟随默认容器；不校验目标在装（悬空 = shell 前置可读错误，登记表流自会标）。 */
    fun onRootfsBindSelect(imageId: String) {
        _uiState.update { it.copy(showBindDialog = false, rootfsId = imageId) }
        viewModelScope.launch { workEnvRepo.setRootfsId(_uiState.value.envId, imageId) }
    }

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

    private fun scheduleSave() {
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(SAVE_DEBOUNCE_MS)
            persistName()
        }
    }

    private fun saveNow() {
        saveJob?.cancel()
        saveJob = null
        viewModelScope.launch { persistName() }
    }

    private suspend fun persistName() {
        val state = _uiState.value
        if (state.envId.isEmpty()) return
        val env = workEnvRepo.getById(state.envId) ?: return
        val newName = state.name.trim().ifBlank { env.name }
        if (newName != env.name) workEnvRepo.rename(env.id, newName)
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
}
