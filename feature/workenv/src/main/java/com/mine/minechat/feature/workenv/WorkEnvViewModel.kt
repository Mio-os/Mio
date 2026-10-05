package com.mine.minechat.feature.workenv

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.WorkEnvFileRepository
import com.mine.minechat.core.domain.repository.WorkEnvRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** 新建/删除弹窗的瞬时状态（不进列表流）。 */
private data class DialogState(
    val showCreate: Boolean = false,
    val createName: String = "",
    val deleteTarget: WorkEnvSummary? = null,
)

/**
 * 工作环境列表页 ViewModel：工作区列表 × 逐项体量快照合并出摘要，弹窗态独立持有
 * （照 KnowledgeBaseViewModel flatMapLatest 先例；stats 是一次性快照，随列表流重发而刷新）。
 * 数据流单向：仓库 Flow → uiState；页面事件 → onXxx 方法。
 */
class WorkEnvViewModel(
    private val workEnvRepo: WorkEnvRepository,
    private val fileRepo: WorkEnvFileRepository,
) : ViewModel() {

    private val dialog = MutableStateFlow(DialogState())

    /** 工作区列表 → 每区 stats 合并为摘要（空列表直接给空，避免 combine 空参崩溃）。 */
    @OptIn(ExperimentalCoroutinesApi::class)   // flatMapLatest 实验 API（行为已稳定，仅标注消警）
    private val summaries = workEnvRepo.workEnvs.flatMapLatest { envs ->
        if (envs.isEmpty()) {
            flowOf(emptyList())
        } else {
            combine(envs.map { env -> flow { emit(env to fileRepo.stats(env.id)) } }) { pairs ->
                pairs.map { pair -> WorkEnvSummary(pair.first, pair.second) }
            }
        }
    }

    val uiState: StateFlow<WorkEnvUiState> = combine(summaries, dialog) { list, d ->
        WorkEnvUiState(
            summaries = list,
            showCreateDialog = d.showCreate,
            createName = d.createName,
            deleteTarget = d.deleteTarget,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WorkEnvUiState())

    fun onCreateClick() {
        dialog.value = DialogState(showCreate = true)
    }

    fun onCreateNameChange(name: String) {
        dialog.value = dialog.value.copy(createName = name)
    }

    fun onDialogDismiss() {
        dialog.value = DialogState()
    }

    /** 确认创建：id = UUID（仓库内铸，方案 D9），默认名 = 用户输入。 */
    fun onCreateConfirm() {
        val name = dialog.value.createName.trim()
        if (name.isEmpty()) return
        dialog.value = DialogState()
        viewModelScope.launch { workEnvRepo.create(name) }
    }

    fun onDeleteRequest(summary: WorkEnvSummary) {
        dialog.value = DialogState(deleteTarget = summary)
    }

    fun onDeleteConfirm() {
        val target = dialog.value.deleteTarget ?: return
        dialog.value = DialogState()
        viewModelScope.launch { workEnvRepo.delete(target.workEnv.id) }
    }
}
