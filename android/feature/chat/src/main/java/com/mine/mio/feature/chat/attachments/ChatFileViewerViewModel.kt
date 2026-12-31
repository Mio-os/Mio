package com.mine.mio.feature.chat.attachments

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.attachment.AttachmentPaths
import com.mine.mio.core.domain.repository.NodeFileRepository
import com.mine.mio.core.editor.doc.EditorDocument
import com.mine.mio.core.editor.format.FileKindResolver
import com.mine.mio.core.editor.ui.AdvancedEditorUiState
import com.mine.mio.core.model.NODE_FILE_READ_MAX_BYTES
import com.mine.mio.core.model.log.MineLog
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 聊天文件内置只读源码查看页 ViewModel：
// 严格通过 NodeFileRepository 读取文本与获取本地/缓存句柄，支持本机零拷贝与云端流式读取。
class ChatFileViewerViewModel(
    private val nodeFiles: NodeFileRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AdvancedEditorUiState(loading = true, readOnly = true))
    val uiState: StateFlow<AdvancedEditorUiState> = _uiState.asStateFlow()

    private var loadedKey: String? = null
    private var loadJob: Job? = null

    fun load(path: String, displayName: String, readFailedText: String, truncatedHint: String) {
        val key = "${nodeFiles.scopeNodeId}::$path"
        if (loadedKey == key) return
        loadedKey = key
        val fallbackTitle = displayName.ifBlank {
            (AttachmentPaths.localPathOf(path) ?: path).substringAfterLast('/').substringAfterLast('\\')
        }
        val kind = FileKindResolver.resolve(fallbackTitle)
        _uiState.value = AdvancedEditorUiState(
            loading = true,
            title = fallbackTitle,
            kind = kind,
            readOnly = true,
        )
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val loaded = try {
                nodeFiles.readText(path, NODE_FILE_READ_MAX_BYTES)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "读取聊天附件文本失败: path=$path", e)
                null
            }
            if (loadedKey != key) return@launch
            if (loaded == null) {
                _uiState.value = AdvancedEditorUiState(
                    loading = false,
                    errorText = readFailedText,
                    title = fallbackTitle,
                    kind = kind,
                    readOnly = true,
                )
                return@launch
            }
            val title = loaded.name.ifBlank { fallbackTitle }
            val doc = EditorDocument.of(loaded.text)
            _uiState.value = AdvancedEditorUiState(
                loading = false,
                document = doc,
                title = title,
                kind = FileKindResolver.resolve(title),
                encodingName = loaded.encoding,
                readOnly = true,
                readOnlyReason = truncatedHint.takeIf { loaded.truncated },
                lineCount = doc.lineCount,
                charCount = doc.length,
                snackbar = truncatedHint.takeIf { loaded.truncated }?.let { AppSnackbarNotice(it, AppSnackbarType.Success) },
            )
        }
    }

    suspend fun openLocalCopy(path: String): File? = try {
        nodeFiles.openLocalCopy(path)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        MineLog.w(TAG, "打开聊天附件本地副本失败: path=$path", e)
        null
    }

    fun onSnackbarConsumed() {
        _uiState.update { it.copy(snackbar = null) }
    }

    private companion object {
        const val TAG = "ChatFileViewerVM"
    }
}
