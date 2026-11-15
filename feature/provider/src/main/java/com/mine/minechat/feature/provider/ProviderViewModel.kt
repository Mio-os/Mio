package com.mine.minechat.feature.provider

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.model.ChatChannelPreset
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

// 提供商列表 VM：读 ProviderRepository，本地持有新建弹窗表单与拖拽排序。
class ProviderViewModel(private val providerRepo: ProviderRepository) : ViewModel() {

    private val dialogState = MutableStateFlow(DialogState())

    // 拖拽排序期间的渲染源（内存序）；结束才一次性写回 Room。
    private val _providers = MutableStateFlow<List<Provider>>(emptyList())
    private var dragging = false

    init {
        // Room 回流驱动内存序；拖拽中忽略回流，避免覆盖拖拽中的顺序。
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

    // 拖动换位：只改内存序，不写库。
    fun onMove(fromIndex: Int, toIndex: Int) {
        dragging = true
        _providers.update { list ->
            val m = list.toMutableList()
            if (fromIndex !in m.indices || toIndex !in 0..m.size) return@update list
            m.add(toIndex, m.removeAt(fromIndex))
            m
        }
    }

    // 拖拽结束：最终顺序一次性写回 Room。
    fun onDragFinished() {
        if (!dragging) return
        dragging = false
        val ids = _providers.value.map { it.id }
        viewModelScope.launch { providerRepo.reorder(ids) }
    }

    // 三点弹层「删除」：打开确认弹窗并暂存目标 id/name。
    fun onDeleteRequest(id: String) {
        val target = _providers.value.firstOrNull { it.id == id } ?: return
        dialogState.update {
            it.copy(showDelete = true, deleteTargetId = target.id, deleteTargetName = target.name)
        }
    }

    // 删除确认：落库删除并重置弹窗。
    fun onDeleteConfirm() {
        val id = dialogState.value.deleteTargetId
        if (id.isNotEmpty()) {
            viewModelScope.launch { providerRepo.delete(id) }
        }
        dialogState.update { it.copy(showDelete = false, deleteTargetId = "", deleteTargetName = "") }
    }

    // 关闭删除弹窗（不删）。
    fun onDismissDelete() {
        dialogState.update { it.copy(showDelete = false) }
    }

    // 右上角 +：打开底部格式弹层。
    fun onAddClick() = dialogState.update { it.copy(showFormatSheet = true) }

    // 选定格式后转名称弹窗。
    fun onFormatPick(type: ProviderType) = dialogState.update {
        it.copy(showFormatSheet = false, show = true, type = type, preset = null)
    }

    fun onPresetPick(preset: ChatChannelPreset) = dialogState.update {
        it.copy(showFormatSheet = false, show = true, type = ProviderType.OpenAI, name = preset.title, preset = preset)
    }

    // 关掉格式弹层 = 放弃新建。
    fun onDismissFormat() = dialogState.update { it.copy(showFormatSheet = false) }

    // 关闭名称弹窗并重置表单。
    fun onDismissCreate() {
        dialogState.value = DialogState()
    }

    // 名称弹窗内改名称。
    fun onCreateNameChange(name: String) = dialogState.update { it.copy(name = name) }

    // 「创建」：写入 Room 并关闭弹窗。
    fun onCreateConfirm() {
        val draft = dialogState.value
        val name = draft.name.trim()
        if (name.isBlank()) return
        val type = draft.type
        viewModelScope.launch {
            providerRepo.upsert(
                Provider(
                    id = UUID.randomUUID().toString(),
                    name = name,
                    type = type,
                    // 按所选格式回填默认地址/路径
                    baseUrl = draft.preset?.baseUrl ?: type.defaultBaseUrl,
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
    val preset: ChatChannelPreset? = null,
    val name: String = "",
    val showDelete: Boolean = false,
    val deleteTargetId: String = "",
    val deleteTargetName: String = "",
)