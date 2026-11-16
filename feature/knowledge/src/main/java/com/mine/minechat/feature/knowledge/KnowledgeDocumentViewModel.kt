package com.mine.minechat.feature.knowledge

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.KnowledgeIndexRepository
import com.mine.minechat.core.editor.doc.EditorDocument
import com.mine.minechat.core.editor.ui.AdvancedEditorUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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

    fun load(docId: String) {
        viewModelScope.launch {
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
}
