package com.mine.mio.feature.container

import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.repository.ContainerFileRepository
import com.mine.mio.core.editor.doc.EditorDocument
import com.mine.mio.core.editor.format.FileKindResolver
import com.mine.mio.core.editor.limit.EditorLimits
import com.mine.mio.core.editor.limit.OpenPolicy
import com.mine.mio.core.editor.ui.AdvancedEditorUiState
import com.mine.mio.core.editor.ui.ReadOnlyViewerUiState
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.text.WindowedTextSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val TAG = "ContainerEditor"

// 工作区文件编辑页 ViewModel：读文件 → 建文档 → 编辑 → 按原编码写回。
//
// 三道守卫（缺一条都会毁数据，全部前置在这里，下游不重复设防）：
//   ① truncated（读取被截断）/ binary → 强制只读：截断态允许保存 = 把用户大文件砍成读取上限；
//   ② 超过可编辑上限 → 降为只读（容量档判定在 core:editor 纯函数）；
//   ③ 保存前比 size+mtime：AI 侧 write_file 随时能改同一文件，不一致必须让用户知道。
//
// ⚠ 每次编辑都要经 syncDoc() 把行数/字符数/脏标记写进 UiState：
// 这些字段若留在 document 内部派生，copy() 出的 UiState 与旧值相等 ⇒ Compose 跳过重组 ⇒
// 保存按钮永远灰着（真机复现过）。
class ContainerFileEditViewModel(
    private val fileRepo: ContainerFileRepository,
    private val serverNodes: ServerNodesController? = null,
) : ViewModel() {

    private val boundNodeId: String? = serverNodes?.activeState?.value?.activeNodeId

    private fun isBoundNodeActive(): Boolean =
        boundNodeId == null || serverNodes?.activeState?.value?.activeNodeId == boundNodeId

    private val _uiState = MutableStateFlow(AdvancedEditorUiState())
    val uiState: StateFlow<AdvancedEditorUiState> = _uiState.asStateFlow()

    // M1.5 只读档独立状态流：非 null = 本文件走窗口化只读浏览（太大不能编辑）。
    // 刻意与 _uiState 分开——两者语义互斥（要么编辑文档、要么只读浏览），
    // 混在一个 state 里会让"有 document 又有 viewer"这种非法组合成为可能。
    private val _readOnlyState = MutableStateFlow<ReadOnlyViewerUiState?>(null)
    val readOnlyState: StateFlow<ReadOnlyViewerUiState?> = _readOnlyState.asStateFlow()

    // 保存守卫用的磁盘基线。null = 拿不到（例如目录条目数被 LIST_MAX_ENTRIES 截断、
    // 或文件不在列表里）——此时**不做守卫③**：宁可放过一次覆盖风险，
    // 也不能把「记得打开、改完却存不进去」变成常态（那是更确定的损失）。
    private var loadedSize: Long? = null
    private var loadedMtime: Long? = null
    private var loadJob: Job? = null
    private val inFlightReadOnlyPages = HashSet<Int>()

    private fun clearReadOnly() {
        inFlightReadOnlyPages.clear()
        windowed?.close()
        windowed = null
        _readOnlyState.value = null
    }

    fun load(envId: String, relPath: String): Job {
        loadJob?.cancel()
        val job = viewModelScope.launch {
            if (!isBoundNodeActive()) return@launch
            _uiState.update { it.copy(loading = true) }
            val entry = try {
                fileRepo.listDir(envId, relPath.substringBeforeLast('/', ""))
                    ?.firstOrNull { it.relPath == relPath }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "列目录读取基线失败 path=$relPath", e)
                null
            }
            if (!isBoundNodeActive()) {
                _uiState.update { it.copy(loading = false) }
                return@launch
            }
            val name = relPath.substringAfterLast('/')
            // 用文件真实字节数判定容量档；列表查不到就按 0 估（此时 readText 会给出真值）
            val bytes = entry?.sizeBytes ?: 0L
            val heap = Runtime.getRuntime().maxMemory()
            val policy = EditorLimits.policyFor(fileBytes = bytes, maxHeapBytes = heap)
            if (policy == OpenPolicy.ExternalOnly) {
                clearReadOnly()
                _uiState.update {
                    it.copy(
                        loading = false,
                        document = null,
                        dirty = false,
                        title = name,
                        relPath = relPath,
                        errorText = "文件过大（${formatBytes(bytes)}），超出编辑器上限 ${formatBytes(EditorLimits.MAX_READONLY_BYTES)}",
                    )
                }
                return@launch
            }
            // 只读档（M1.5）：超可编辑上限的文件**不读进内存**，改走窗口化分页只读浏览。
            // 200MB 以内都能打开；超出才是真正的外部打开。
            if (policy == OpenPolicy.ReadOnly) {
                // 就地执行（不再 launch 一层）：load 自己已在协程里，
                // 再套一层会让"打开完成"与"调用返回"脱钩，宿主拿到的还是空状态。
                openReadOnly(envId, relPath, name, bytes, heap)
                return@launch
            }
            // 读上限必须按本机可编辑档给出：用仓库缺省的 512KB 会让 1MB 文件一打开就截断 = 被迫只读。
            val editableCap = EditorLimits.editableBytes(heap).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            var readError: Exception? = null
            val read = try {
                fileRepo.readText(envId, relPath, maxBytes = editableCap)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "读取文本文件失败 path=$relPath", e)
                readError = e
                null
            }
            if (!isBoundNodeActive()) {
                _uiState.update { it.copy(loading = false) }
                return@launch
            }
            if (read == null) {
                clearReadOnly()
                val detail = readError?.message?.trim().orEmpty()
                val errorMsg = when {
                    readError == null -> "读取失败（文件不存在或无权限）"
                    detail.isNotEmpty() -> "读取失败：$detail"
                    else -> "读取失败（网络或 IO 异常）"
                }
                _uiState.update {
                    it.copy(
                        loading = false,
                        document = null,
                        dirty = false,
                        title = name,
                        relPath = relPath,
                        errorText = errorMsg,
                    )
                }
                return@launch
            }
            if (read.binary) {
                clearReadOnly()
                _uiState.update {
                    it.copy(
                        loading = false,
                        document = null,
                        dirty = false,
                        title = name,
                        relPath = relPath,
                        errorText = "二进制文件不支持文本编辑",
                    )
                }
                return@launch
            }
            // 读完才知道真实字节数（列表可能查不到条目）：容量档按真值重判，
            // 避免「列表不命中就当 0 字节 ⇒ 判可编辑 ⇒ 实际截断」的误判。
            val realPolicy = EditorLimits.policyFor(fileBytes = read.totalBytes, maxHeapBytes = heap)
            val doc = EditorDocument.of(read.text)
            loadedSize = entry?.sizeBytes ?: read.totalBytes
            loadedMtime = entry?.lastModified
            val readOnlyReason = when {
                read.truncated -> "只读 · 文件超过读取上限（${formatBytes(read.totalBytes)}），保存会截断原文件"
                realPolicy == OpenPolicy.ReadOnly ->
                    "只读 · 文件过大（${formatBytes(read.totalBytes)}），本机可编辑上限 ${formatBytes(EditorLimits.editableBytes(heap))}"
                else -> null
            }
            clearReadOnly()
            _uiState.update {
                it.copy(
                    loading = false,
                    errorText = null,
                    document = doc,
                    title = name,
                    relPath = relPath,
                    kind = FileKindResolver.resolve(name),
                    encodingName = read.encoding,
                    readOnly = readOnlyReason != null,
                    readOnlyReason = readOnlyReason,
                    wrap = !EditorLimits.wrapOffByDefault(read.totalBytes),
                    lineCount = doc.lineCount,
                    charCount = doc.length,
                    dirty = false,
                )
            }
        }
        loadJob = job
        return job
    }

    // 块回灌：整块替换（行数可能变，整段替换语义最清楚）
    fun onCommitBlock(fromLine: Int, toLine: Int, text: String) {
        val doc = _uiState.value.document ?: return
        doc.replaceBlock(fromLine, toLine, text)
        syncDoc()
    }

    // ── M1.5 只读档：窗口化分页浏览（整份不进内存） ──

    private var windowed: WindowedTextSource? = null

    // 只读档打开：suspend（由 load 的协程直接调用，不再自带 launch——
    // 自带 launch 会让调用方在"还没打开"时就继续往下走）
    private suspend fun openReadOnly(envId: String, relPath: String, name: String, bytes: Long, heap: Long) {
        if (!isBoundNodeActive()) {
            _uiState.update { it.copy(loading = false) }
            return
        }
        val src = try {
            fileRepo.openWindowed(envId, relPath)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MineLog.w(TAG, "只读档打开失败 path=$relPath", e)
            null
        }
        if (!isBoundNodeActive()) {
            src?.close()
            _uiState.update { it.copy(loading = false) }
            return
        }
        if (src == null) {
            inFlightReadOnlyPages.clear()
            windowed?.close()
            windowed = null
            _uiState.update { it.copy(loading = false, document = null, errorText = null, dirty = false) }
            _readOnlyState.value = ReadOnlyViewerUiState(
                title = name,
                relPath = relPath,
                loading = false,
                errorText = "读取失败（文件不存在或无权限）",
            )
            return
        }
        inFlightReadOnlyPages.clear()
        windowed?.close()
        windowed = src
        _uiState.update { it.copy(loading = false, document = null, errorText = null, dirty = false) }
        val reason = "只读 · 文件 ${formatBytes(bytes)}，超过本机可编辑上限 " +
            formatBytes(EditorLimits.editableBytes(heap))
        _readOnlyState.value = ReadOnlyViewerUiState(
            title = name,
            relPath = relPath,
            kind = FileKindResolver.resolve(name),
            source = src,
            encodingName = src.encodingName,
            lineCount = src.lineCount,
            loading = false,
            readOnlyReason = reason,
        )
    }

    // 只读视图页加载：把该页的行读出来进缓存（按页号去重，在途/已缓存均忽略；临时读失败不写空洞污染缓存）
    fun loadReadOnlyPage(page: Int, fromLine: Int, toLine: Int) {
        if (!isBoundNodeActive()) return
        val src = windowed ?: return
        val cur = _readOnlyState.value ?: return
        if (cur.pageCache.containsKey(page) || !inFlightReadOnlyPages.add(page)) return
        viewModelScope.launch {
            try {
                val lines = src.readLines(fromLine, toLine)
                if (!isBoundNodeActive() || windowed !== src) return@launch
                _readOnlyState.update { it?.copy(pageCache = it.pageCache + (page to lines)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "只读分页读取失败 page=$page", e)
            } finally {
                if (windowed === src) {
                    inFlightReadOnlyPages.remove(page)
                }
            }
        }
    }

    fun save(envId: String) {
        if (!isBoundNodeActive()) return
        val state = _uiState.value
        val doc = state.document ?: return
        if (state.readOnly || state.saving || !state.dirty) return
        val savedRevision = doc.revision
        val contentToWrite = doc.text()
        _uiState.update { it.copy(saving = true) }
        viewModelScope.launch {
            try {
                // 守卫③：磁盘已被他方（AI 工作流 / 另一端编辑）改动 ⇒ 不静默覆盖。
                // 只在「基线完整（size+mtime 都拿到了）且此刻仍查得到该条目」时判；
                // 任一缺失就跳过守卫——把「能打开、改完存不进去」变成常态是更确定的损失。
                val baseSize = loadedSize
                val baseMtime = loadedMtime
                val current = try {
                    fileRepo.listDir(envId, state.relPath.substringBeforeLast('/', ""))
                        ?.firstOrNull { it.relPath == state.relPath }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w(TAG, "保存前核对磁盘基线失败 path=${state.relPath}", e)
                    null
                }
                if (!isBoundNodeActive()) return@launch
                val changed = current != null && baseSize != null && baseMtime != null &&
                    (current.sizeBytes != baseSize || current.lastModified != baseMtime)
                if (changed) {
                    MineLog.w(TAG, "保存中止：磁盘已变化 path=${state.relPath}")
                    _uiState.update { it.copy(saving = false, snackbar = AppSnackbarNotice("磁盘文件已被改动，请返回重新打开后再编辑", AppSnackbarType.Error)) }
                    return@launch
                }
                var writeError: Exception? = null
                val ok = try {
                    fileRepo.writeText(
                        containerId = envId,
                        relPath = state.relPath,
                        content = contentToWrite,
                        encodingName = state.encodingName,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w(TAG, "写入文件异常 path=${state.relPath}", e)
                    writeError = e
                    false
                }
                if (!isBoundNodeActive()) return@launch
                if (ok) {
                    if (doc.revision == savedRevision) {
                        doc.markSaved()
                    }
                    // 写完刷新磁盘基线：否则连存两次会被守卫③误判「磁盘已变」。
                    // 注意 mtime 可能因文件系统精度不变、size 一定变——两个都取，取不到就置 null
                    // 让下一次把它当「无基线」而非「已变化」（宁可放过一次误判，也不误拒正常保存）。
                    val after = try {
                        fileRepo.listDir(envId, state.relPath.substringBeforeLast('/', ""))
                            ?.firstOrNull { it.relPath == state.relPath }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        MineLog.w(TAG, "保存后刷新磁盘基线失败 path=${state.relPath}", e)
                        null
                    }
                    if (!isBoundNodeActive()) return@launch
                    loadedSize = after?.sizeBytes
                    loadedMtime = after?.lastModified
                    _uiState.update {
                        it.copy(
                            saving = false,
                            snackbar = AppSnackbarNotice("已保存", AppSnackbarType.Success),
                            dirty = doc.revision != savedRevision || doc.dirty,
                        )
                    }
                } else {
                    val detail = writeError?.message?.trim().orEmpty()
                    val errorMsg = when {
                        writeError == null -> "保存失败（超出写入上限或无权限）"
                        detail.isNotEmpty() -> "保存失败：$detail"
                        else -> "保存失败（网络或 IO 异常）"
                    }
                    MineLog.w(TAG, "保存失败 path=${state.relPath}, reason=$errorMsg")
                    _uiState.update { it.copy(saving = false, snackbar = AppSnackbarNotice(errorMsg, AppSnackbarType.Error)) }
                }
            } finally {
                _uiState.update { cur -> if (cur.saving) cur.copy(saving = false) else cur }
            }
        }
    }

    // 一次性提示消费（避免同一句在每次重组时反复弹）
    fun onSnackbarConsumed() = _uiState.update { it.copy(snackbar = null) }

    // VM 销毁时释放窗口化源（当前实现每次读取自开自关，close 是留口，仍按契约调用）
    override fun onCleared() {
        windowed?.close()
        windowed = null
        super.onCleared()
    }

    // 文档改动后把镜像字段同步进 UiState（重组靠它变化才发生）
    private fun syncDoc() = _uiState.update {
        val doc = it.document
        it.copy(
            lineCount = doc?.lineCount ?: 0,
            charCount = doc?.length ?: 0,
            dirty = doc?.dirty ?: false,
        )
    }

    private fun formatBytes(bytes: Long): String = com.mine.mio.core.designsystem.format.formatByteSize(bytes)
}
