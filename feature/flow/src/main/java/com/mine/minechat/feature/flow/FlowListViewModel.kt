package com.mine.minechat.feature.flow

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.FlowRepository
import com.mine.minechat.core.model.FlowGraph
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** 新建/删除弹窗的临时状态（不进列表流）。 */
private data class DialogState(
    val showCreate: Boolean = false,
    val createName: String = "",
    val deleteTarget: FlowGraph? = null,
)

/**
 * 流程图列表页 ViewModel（#65 M0）：仓库流 → uiState；事件 → onXxx。
 * 新建 = 空图落库（id = 纯 UUID v4），编辑在详情页；删除 = 死引用由消费方读侧过滤。
 */
class FlowListViewModel(
    private val flowRepo: FlowRepository,
) : ViewModel() {

    private val dialog = MutableStateFlow(DialogState())

    val uiState: StateFlow<FlowListUiState> = combine(flowRepo.flows, dialog) { list, d ->
        FlowListUiState(
            flows = list,
            showCreateDialog = d.showCreate,
            createName = d.createName,
            deleteTarget = d.deleteTarget,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FlowListUiState())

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
            flowRepo.save(FlowGraph(id = UUID.randomUUID().toString(), name = name))
        }
    }

    fun onDeleteRequest(target: FlowGraph) {
        dialog.value = dialog.value.copy(deleteTarget = target)
    }

    fun onDeleteConfirm() {
        val target = dialog.value.deleteTarget ?: return
        dialog.value = DialogState()
        viewModelScope.launch { flowRepo.delete(target.id) }
    }
}
