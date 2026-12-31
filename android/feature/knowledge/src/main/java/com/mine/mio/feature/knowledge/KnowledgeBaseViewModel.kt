package com.mine.mio.feature.knowledge

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.KnowledgeIndexRepository
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.catch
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

    private val _events = MutableSharedFlow<AppSnackbarNotice>(extraBufferCapacity = 4)
    val events: SharedFlow<AppSnackbarNotice> = _events.asSharedFlow()

    // 知识库列表 → 每库文档流合并为摘要（空列表直接给空，单库文档慢/失败不阻塞整页骨架与弹窗）
    @OptIn(ExperimentalCoroutinesApi::class)
    private val summaries: StateFlow<List<KnowledgeSummary>?> = knowledgeBaseRepo.knowledgeBases
        .catch { e ->
            MineLog.w(TAG, "拉取知识库列表失败", e)
            emit(emptyList())
        }
        .flatMapLatest { kbs ->
            if (kbs.isEmpty()) {
                flowOf(emptyList())
            } else {
                combine(
                    kbs.map { kb ->
                        indexRepo.documents(kb.id)
                            .catch { e ->
                                MineLog.w(TAG, "拉取知识库文档流失败: kbId=${kb.id}", e)
                                emit(emptyList())
                            }
                            .onStart { emit(emptyList()) }
                            .map { docs -> kb to docs }
                    },
                ) { pairs ->
                    pairs.map { (kb, docs) -> kb.toSummary(docs.map { it.status }) }
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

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
            try {
                knowledgeBaseRepo.create(name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "创建知识库失败: name=$name", e)
                val detail = e.message?.trim().orEmpty()
                _events.tryEmit(
                    AppSnackbarNotice(
                        if (detail.isNotEmpty()) "创建失败：$detail" else "创建知识库失败，请重试",
                        AppSnackbarType.Error,
                    ),
                )
            }
        }
    }

    fun onDeleteRequest(summary: KnowledgeSummary) {
        dialog.value = DialogState(deleteTarget = summary)
    }

    fun onDeleteConfirm() {
        val target = dialog.value.deleteTarget ?: return
        val id = target.knowledgeBase.id
        dialog.value = DialogState()
        viewModelScope.launch {
            try {
                knowledgeBaseRepo.delete(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "删除知识库失败: kbId=$id", e)
                val detail = e.message?.trim().orEmpty()
                _events.tryEmit(
                    AppSnackbarNotice(
                        if (detail.isNotEmpty()) "删除失败：$detail" else "删除知识库失败，请重试",
                        AppSnackbarType.Error,
                    ),
                )
            }
        }
    }

    private companion object {
        const val TAG = "KnowledgeBaseViewModel"
    }
}
