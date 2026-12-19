package com.mine.mio.feature.knowledge

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.KnowledgeIndexRepository
import com.mine.mio.core.editor.doc.EditorDocument
import com.mine.mio.core.editor.ui.AdvancedEditorUiState
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class KnowledgeDocumentUiState(
    val editor: AdvancedEditorUiState = AdvancedEditorUiState(readOnly = true),
    @StringRes val error: Int? = null,
)

class KnowledgeDocumentViewModel(
    private val repository: KnowledgeIndexRepository,
) : ViewModel() {
    private val _uiState = MutableStateFlow(KnowledgeDocumentUiState())
    internal val uiState = _uiState.asStateFlow()
    private var loadJob: Job? = null

    fun load(docId: String) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            try {
                val source = repository.readDocumentSource(docId)
                if (source == null) {
                    showError(R.string.knowledge_doc_source_missing)
                    return@launch
                }
                val doc = withContext(Dispatchers.Default) { EditorDocument.of(source.text) }
                _uiState.value = KnowledgeDocumentUiState(
                    editor = AdvancedEditorUiState(
                        loading = false,
                        document = doc,
                        title = source.name,
                        readOnly = true,
                        lineCount = doc.lineCount,
                        charCount = doc.length,
                    ),
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                MineLog.w(TAG, "读取知识库文档原文失败: docId=$docId", error)
                showError(R.string.knowledge_doc_source_failed)
            }
        }
    }

    private fun showError(@StringRes message: Int) {
        _uiState.value = KnowledgeDocumentUiState(
            editor = AdvancedEditorUiState(loading = false, readOnly = true),
            error = message,
        )
    }

    private companion object {
        const val TAG = "KnowledgeDocumentViewModel"
    }
}
