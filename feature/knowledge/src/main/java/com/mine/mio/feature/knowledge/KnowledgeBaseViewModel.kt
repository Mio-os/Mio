package com.mine.mio.feature.knowledge

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.KnowledgeIndexRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// 新建/删除弹窗的瞬时状态（不进列表流）
private data class DialogState(
    val showCreate: Boolean = false,
    val createName: String = "",
    val deleteTarget: KnowledgeSummary? = null,
)

// 知识库列表页 ViewModel：列表 × 各库文档流合并出摘要，弹窗态独立持有
class KnowledgeBaseViewModel(
    private val knowledgeBaseRepo: KnowledgeBaseRepository,
    private val indexRepo: KnowledgeIndexRepository,
) : ViewModel() {

    private val dialog = MutableStateFlow(DialogState())

    // 知识库列表 → 每库文档流合并为摘要（空列表直接给空，单库文档慢/失败不阻塞整页骨架与弹窗）
    @OptIn(ExperimentalCoroutinesApi::class)
    private val summaries: StateFlow<List<KnowledgeSummary>?> = knowledgeBaseRepo.knowledgeBases.flatMapLatest { kbs ->
        if (kbs.isEmpty()) {
            flowOf(emptyList())
        } else {
            combine(
                kbs.map { kb ->
                    indexRepo.documents(kb.id)
                        .onStart { emit(emptyList()) }
                        .map { docs -> kb to docs }
                },
            ) { pairs ->
                pairs.map { (kb, docs) -> kb.toSummary(docs.map { it.status }) }
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val uiState: StateFlow<KnowledgeBaseUiState> = combine(summaries, dialog) { list, d ->
        KnowledgeBaseUiState(
            summaries = list.orEmpty(),
            loaded = list != null,
            showCreateDialog = d.showCreate,
            createName = d.createName,
            deleteTarget = d.deleteTarget,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), KnowledgeBaseUiState(loaded = false))

    fun onCreateClick() {
        dialog.value = DialogState(showCreate = true)
    }

    fun onCreateNameChange(name: String) {
        dialog.value = dialog.value.copy(createName = name)
    }

    fun onDialogDismiss() {
        dialog.value = DialogState()
    }

    fun onCreateConfirm() {
        val name = dialog.value.createName.trim()
        if (name.isEmpty()) return
        dialog.value = DialogState()
        viewModelScope.launch {
            knowledgeBaseRepo.create(name)
        }
    }

    fun onDeleteRequest(summary: KnowledgeSummary) {
        dialog.value = DialogState(deleteTarget = summary)
    }

    fun onDeleteConfirm() {
        val target = dialog.value.deleteTarget ?: return
        dialog.value = DialogState()
        viewModelScope.launch { knowledgeBaseRepo.delete(target.knowledgeBase.id) }
    }
}
