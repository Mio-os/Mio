package com.mine.minechat.feature.provider

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.domain.repository.ProviderRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

/** 提供商列表 VM：数据来自 ProviderRepository（Room），新建弹窗表单本地持有。 */
class ProviderViewModel(private val providerRepo: ProviderRepository) : ViewModel() {

    private val dialogState = MutableStateFlow(DialogState())

    // 拖拽排序期间的渲染源（内存序）：onMove 只在这里同步换位、不碰 Room；
    // 拖拽结束 onDragFinished 才把最终顺序一次性写回 Room。
    private val _providers = MutableStateFlow<List<Provider>>(emptyList())
    private var dragging = false

    init {
        // 初始列表 / 新建 / 删除 / 外部顺序变化由 Room 回流驱动内存序；
        // 拖拽中忽略回流（此期间不应有 Room 写，仅防御），避免覆盖拖拽中的内存序。
        viewModelScope.launch {
            providerRepo.providers.collect { if (!dragging) _providers.value = it }
        }
    }

    val uiState: StateFlow<ProviderUiState> = combine(
        _providers,
        dialogState,
    ) { providers, dialog ->
        ProviderUiState(
            providers = providers,
            showFormatSheet = dialog.showFormatSheet,
            showCreateDialog = dialog.show,
            createType = dialog.type,
            createName = dialog.name,
            showDeleteDialog = dialog.showDelete,
            deleteTargetId = dialog.deleteTargetId,
            deleteTargetName = dialog.deleteTargetName,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ProviderUiState())

    /** 拖动排序：同步在内存序里把 from 项移到 to 位，不写库（避免拖拽中异步落库与视觉动画竞态导致瞬移）。 */
    fun onMove(fromIndex: Int, toIndex: Int) {
        dragging = true
        _providers.update { list ->
            val m = list.toMutableList()
            if (fromIndex !in m.indices || toIndex !in 0..m.size) return@update list
            m.add(toIndex, m.removeAt(fromIndex))
            m
        }
    }

    /** 拖拽结束：把最终内存序一次性写回 Room。 */
    fun onDragFinished() {
        if (!dragging) return
        dragging = false
        val ids = _providers.value.map { it.id }
        viewModelScope.launch { providerRepo.reorder(ids) }
    }

    /** 三点弹层「删除」：关弹层后打开删除确认弹窗，暂存目标 id/name。 */
    fun onDeleteRequest(id: String) {
        val target = _providers.value.firstOrNull { it.id == id } ?: return
        dialogState.update {
            it.copy(showDelete = true, deleteTargetId = target.id, deleteTargetName = target.name)
        }
    }

    /** 删除弹窗「删除」：落库删除并重置弹窗。 */
    fun onDeleteConfirm() {
        val id = dialogState.value.deleteTargetId
        if (id.isNotEmpty()) {
            viewModelScope.launch { providerRepo.delete(id) }
        }
        dialogState.update { it.copy(showDelete = false, deleteTargetId = "", deleteTargetName = "") }
    }

    /** 关闭删除弹窗（不删）。 */
    fun onDismissDelete() {
        dialogState.update { it.copy(showDelete = false) }
    }

    /** 右上角 + ：打开**底部格式弹层**（第一步）。 */
    fun onAddClick() = dialogState.update { it.copy(showFormatSheet = true) }

    /** 底部弹层选定格式 → 转名称弹窗（格式已定型）。 */
    fun onFormatPick(type: ProviderType) = dialogState.update {
        it.copy(showFormatSheet = false, show = true, type = type)
    }

    /** 关掉格式弹层 = 放弃新建。 */
    fun onDismissFormat() = dialogState.update { it.copy(showFormatSheet = false) }

    /** 关闭名称弹窗并重置表单。 */
    fun onDismissCreate() {
        dialogState.value = DialogState()
    }

    /** 名称弹窗内改名称。 */
    fun onCreateNameChange(name: String) = dialogState.update { it.copy(name = name) }

    /** 弹窗「创建」：写入 Room，再关闭弹窗。 */
    fun onCreateConfirm() {
        val name = dialogState.value.name.trim()
        if (name.isBlank()) return
        val type = dialogState.value.type
        viewModelScope.launch {
            providerRepo.upsert(
                Provider(
                    id = UUID.randomUUID().toString(),
                    name = name,
                    type = type,
                    // 新建即按所选格式回填该格式的唯一一份默认地址/路径（格式创建即定型，见 Provider KDoc）
                    baseUrl = type.defaultBaseUrl,
                    path = type.defaultPath,
                ),
            )
        }
        onDismissCreate()
    }
}

private data class DialogState(
    val showFormatSheet: Boolean = false,
    val show: Boolean = false,
    val type: ProviderType = ProviderType.OpenAI,
    val name: String = "",
    val showDelete: Boolean = false,
    val deleteTargetId: String = "",
    val deleteTargetName: String = "",
)