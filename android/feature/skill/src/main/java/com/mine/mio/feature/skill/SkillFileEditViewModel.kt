package com.mine.mio.feature.skill

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.editor.doc.EditorDocument
import com.mine.mio.core.editor.format.FileKindResolver
import com.mine.mio.core.editor.ui.AdvancedEditorUiState
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 技能文件编辑页 ViewModel：读全文 → 建 EditorDocument → 块编辑 → 写回（对接全局 AdvancedEditorPage）
class SkillFileEditViewModel(
    private val repo: SkillRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AdvancedEditorUiState())
    val uiState: StateFlow<AdvancedEditorUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null

    fun load(skillName: String, relPath: String) {
        loadJob?.cancel()
        val name = relPath.substringAfterLast('/')
        _uiState.update { it.copy(loading = true) }
        loadJob = viewModelScope.launch {
            var readError: String? = null
            val text = try {
                repo.readText(skillName, relPath)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "read skill file failed: skill=$skillName path=$relPath", e)
                readError = formatSkillError(e, "读取文件失败")
                null
            }
            if (text == null) {
                _uiState.update {
                    it.copy(
                        loading = false,
                        document = null,
                        dirty = false,
                        title = name,
                        relPath = relPath,
                        errorText = readError ?: repo.errorMessage ?: "文件不存在",
                    )
                }
                return@launch
            }
            val doc = EditorDocument.of(text)
            _uiState.update {
                it.copy(
                    loading = false,
                    errorText = null,
                    document = doc,
                    title = name,
                    relPath = relPath,
                    kind = FileKindResolver.resolve(name),
                    encodingName = "UTF-8",
                    lineCount = doc.lineCount,
                    charCount = doc.length,
                    dirty = false,
                )
            }
        }
    }

    fun onCommitBlock(fromLine: Int, toLine: Int, text: String) {
        val doc = _uiState.value.document ?: return
        doc.replaceBlock(fromLine, toLine, text)
        syncDoc()
    }

    fun save(skillName: String) {
        val state = _uiState.value
        val doc = state.document ?: return
        if (state.readOnly || state.saving || !state.dirty) return
        val savedRevision = doc.revision
        val contentToWrite = doc.text()
        _uiState.update { it.copy(saving = true) }
        viewModelScope.launch {
            try {
                var writeError: String? = null
                val ok = try {
                    repo.writeText(skillName, state.relPath, contentToWrite)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w(TAG, "save skill file failed: skill=$skillName path=${state.relPath}", e)
                    writeError = formatSkillError(e, "保存失败")
                    false
                }
                if (ok) {
                    if (doc.revision == savedRevision) {
                        doc.markSaved()
                    }
                    _uiState.update {
                        it.copy(
                            saving = false,
                            dirty = doc.revision != savedRevision || doc.dirty,
                            snackbar = AppSnackbarNotice("已保存", AppSnackbarType.Success),
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            saving = false,
                            snackbar = AppSnackbarNotice(writeError ?: repo.errorMessage ?: "保存失败", AppSnackbarType.Error),
                        )
                    }
                }
            } finally {
                _uiState.update { cur -> if (cur.saving) cur.copy(saving = false) else cur }
            }
        }
    }

    fun onSnackbarConsumed() = _uiState.update { it.copy(snackbar = null) }

    // 文档改动后同步镜像字段进 UiState，驱动 Compose 重组（保存按钮亮起/行字数更新）
    private fun syncDoc() = _uiState.update {
        val doc = it.document
        it.copy(
            lineCount = doc?.lineCount ?: 0,
            charCount = doc?.length ?: 0,
            dirty = doc?.dirty ?: false,
        )
    }

    private companion object {
        const val TAG = "SkillFileEditViewModel"
    }
}
