package com.mine.mio.feature.flow

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.FlowRepository
import com.mine.mio.core.model.FlowGraph
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// 新建/删除弹窗的临时状态（不进列表流）。
private data class DialogState(
    val showCreate: Boolean = false,
    val createName: String = "",
    val deleteTarget: FlowGraph? = null,
)

// 流程图列表页 ViewModel：仓库流映射 uiState，暴露新建/删除事件。
class FlowListViewModel(
    private val flowRepo: FlowRepository,
) : ViewModel() {

    private val dialog = MutableStateFlow(DialogState())

    val uiState: StateFlow<FlowListUiState> = combine(flowRepo.flows, dialog) { list, d ->
        FlowListUiState(
            flows = list,
            loaded = true,
            showCreateDialog = d.showCreate,
            createName = d.createName,
            deleteTarget = d.deleteTarget,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FlowListUiState(loaded = false))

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
