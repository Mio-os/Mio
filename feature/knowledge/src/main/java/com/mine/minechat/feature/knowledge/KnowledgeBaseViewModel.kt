package com.mine.minechat.feature.knowledge

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.KnowledgeBaseRepository
import com.mine.minechat.core.domain.repository.KnowledgeIndexRepository
import com.mine.minechat.core.model.KnowledgeBase
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

/** 新建/删除弹窗的瞬时状态（不进列表流）。 */
private data class DialogState(
    val showCreate: Boolean = false,
    val createName: String = "",
    val deleteTarget: KnowledgeSummary? = null,
)

/**
 * 知识库列表页 ViewModel：知识库列表 × 各库文档流合并出摘要，弹窗态独立持有。
 * 数据流单向：仓库 Flow → uiState；页面事件 → onXxx 方法。
 */
class KnowledgeBaseViewModel(
    private val knowledgeBaseRepo: KnowledgeBaseRepository,
    private val indexRepo: KnowledgeIndexRepository,
) : ViewModel() {

    private val dialog = MutableStateFlow(DialogState())

    /** 知识库列表 → 每库文档流逐一合并为摘要（空列表直接给空，避免 combine 空参崩溃）。 */
    @OptIn(ExperimentalCoroutinesApi::class)   // flatMapLatest 实验 API（行为已稳定，仅标注消警）
    private val summaries = knowledgeBaseRepo.knowledgeBases.flatMapLatest { kbs ->
        if (kbs.isEmpty()) {
            flowOf(emptyList())
        } else {
            combine(kbs.map { kb -> indexRepo.documents(kb.id).map { docs -> kb to docs } }) { pairs ->
                pairs.map { (kb, docs) -> kb.toSummary(docs.map { it.status }) }
            }
        }
    }

    val uiState: StateFlow<KnowledgeBaseUiState> = combine(summaries, dialog) { list, d ->
        KnowledgeBaseUiState(
            summaries = list,
            showCreateDialog = d.showCreate,
            createName = d.createName,
            deleteTarget = d.deleteTarget,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), KnowledgeBaseUiState())

    fun onCreateClick() {
        dialog.value = DialogState(showCreate = true)
    }

    fun onCreateNameChange(name: String) {
        dialog.value = dialog.value.copy(createName = name)
    }

    fun onDialogDismiss() {
        dialog.value = DialogState()
    }

    /** 确认创建：id = 纯 UUID v4（档 B 统一，2026-10-10），配置字段全走默认值（topK=5 / 阈值0.5 / 维度空）。 */
    fun onCreateConfirm() {
        val name = dialog.value.createName.trim()
        if (name.isEmpty()) return
        dialog.value = DialogState()
        viewModelScope.launch {
            knowledgeBaseRepo.upsert(
                KnowledgeBase(id = UUID.randomUUID().toString(), name = name, createdAt = System.currentTimeMillis())
            )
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
