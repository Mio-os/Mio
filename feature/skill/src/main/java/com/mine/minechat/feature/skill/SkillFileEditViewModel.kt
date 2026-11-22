package com.mine.minechat.feature.skill

import com.mine.minechat.core.designsystem.component.AppSnackbarNotice
import com.mine.minechat.core.designsystem.component.AppSnackbarType
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.SkillRepository
import com.mine.minechat.core.editor.doc.EditorDocument
import com.mine.minechat.core.editor.format.FileKindResolver
import com.mine.minechat.core.editor.ui.AdvancedEditorUiState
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

    fun load(skillName: String, relPath: String) {
        val name = relPath.substringAfterLast('/')
        _uiState.update {
            it.copy(
                loading = true,
                errorText = null,
                document = null,
                title = name,
                relPath = relPath,
                dirty = false,
            )
        }
        viewModelScope.launch {
            val text = repo.readText(skillName, relPath)
            if (text == null) {
                _uiState.update {
                    it.copy(
                        loading = false,
                        title = name,
                        relPath = relPath,
                        errorText = repo.errorMessage ?: "文件不存在",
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
        viewModelScope.launch {
            _uiState.update { it.copy(saving = true) }
            val ok = repo.writeText(skillName, state.relPath, doc.text())
            if (ok) {
                doc.markSaved()
                _uiState.update { it.copy(saving = false, dirty = false, snackbar = AppSnackbarNotice("已保存", AppSnackbarType.Success)) }
            } else {
                _uiState.update { it.copy(saving = false, snackbar = AppSnackbarNotice(repo.errorMessage ?: "保存失败", AppSnackbarType.Error)) }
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
}
