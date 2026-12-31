package com.mine.mio.feature.provider

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

// 提供商列表 VM：读 ProviderRepository，本地持有新建弹窗表单与拖拽排序。
class ProviderViewModel(private val providerRepo: ProviderRepository) : ViewModel() {

    private val dialogState = MutableStateFlow(DialogState())

    // 拖拽排序期间的渲染源（内存序）；null = 首包尚未返回（用于首帧骨架占位，避免先闪「暂无」）。
    private val _providers = MutableStateFlow<List<Provider>?>(null)
    private var lastConfirmedProviders: List<Provider>? = null
    private var dragging = false
    // 落库闸门：写库未提交或 Room 尚未吐出终序前，挡住可能仍在途的旧序回流，防止松手闪回原位。
    private var pendingReorders = 0
    private var pendingOrder: List<String>? = null
    private var reorderSeq = 0L
    private val reorderLock = Mutex()

    private val _events = MutableSharedFlow<AppSnackbarNotice>(extraBufferCapacity = 4)
    val events: SharedFlow<AppSnackbarNotice> = _events.asSharedFlow()

    private fun notify(text: String, type: AppSnackbarType) {
        _events.tryEmit(AppSnackbarNotice(text, type))
    }

    init {
        // Room 回流驱动内存序；拖拽中/写库中忽略回流，等待终序确认（若发生增删则直接放行）。
        viewModelScope.launch {
            providerRepo.providers
                .catch { err ->
                    MineLog.w(TAG, "拉取提供商列表失败: ${err.message}", err)
                    if (_providers.value == null) _providers.value = emptyList()
                }
                .collect { incoming ->
                    lastConfirmedProviders = incoming
                    if (dragging || pendingReorders > 0) return@collect
                    val expected = pendingOrder
                    if (expected != null) {
                        val incomingIds = incoming.map { it.id }
                        if (incomingIds == expected || incomingIds.toSet() != expected.toSet()) {
                            pendingOrder = null
                            _providers.value = incoming
                        }
                        return@collect
                    }
                    _providers.value = incoming
                }
        }
    }

    val uiState: StateFlow<ProviderUiState> = combine(
        _providers,
        dialogState,
    ) { providers, dialog ->
        ProviderUiState(
            providers = providers.orEmpty(),
            loaded = providers != null,
            showTemplateSheet = dialog.showTemplateSheet,
            showDeleteDialog = dialog.showDelete,
            deleteTargetId = dialog.deleteTargetId,
            deleteTargetName = dialog.deleteTargetName,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ProviderUiState(loaded = false))

    // 拖动换位：只改内存序，不写库。
    fun onMove(fromIndex: Int, toIndex: Int) {
        val current = _providers.value ?: return
        if (fromIndex !in current.indices || toIndex !in current.indices || fromIndex == toIndex) return
        dragging = true
        _providers.update { list ->
            val m = (list ?: return@update list).toMutableList()
            if (fromIndex !in m.indices || toIndex !in m.indices) return@update list
            m.add(toIndex, m.removeAt(fromIndex))
            m
        }
    }

    // 拖拽结束：最终顺序串行写回仓库，写完并收到终序回流前屏蔽旧序快照；失败回滚内存序并弹错不崩。
    fun onDragFinished() {
        if (!dragging) return
        dragging = false
        val ids = _providers.value.orEmpty().map { it.id }
        val seq = ++reorderSeq
        pendingOrder = ids
        pendingReorders++
        viewModelScope.launch {
            try {
                reorderLock.withLock { providerRepo.reorder(ids) }
            } catch (e: CancellationException) {
                if (reorderSeq == seq) pendingOrder = null
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "保存提供商排序失败", e)
                if (reorderSeq == seq) {
                    pendingOrder = null
                    if (!dragging) {
                        lastConfirmedProviders?.let { _providers.value = it }
                    }
                }
                val detail = e.message?.trim().orEmpty()
                notify(if (detail.isNotEmpty()) "保存排序失败：$detail" else "保存排序失败，请重试", AppSnackbarType.Error)
            } finally {
                pendingReorders--
            }
        }
    }

    // 三点弹层「删除」：打开确认弹窗并暂存目标 id/name。
    fun onDeleteRequest(id: String) {
        val target = _providers.value.orEmpty().firstOrNull { it.id == id } ?: return
        dialogState.update {
            it.copy(showDelete = true, deleteTargetId = target.id, deleteTargetName = target.name)
        }
    }

    // 删除确认：落库删除并重置弹窗。
    fun onDeleteConfirm() {
        val id = dialogState.value.deleteTargetId
        if (id.isNotEmpty()) {
            viewModelScope.launch {
                try {
                    providerRepo.delete(id)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w(TAG, "删除提供商失败: id=$id", e)
                    val detail = e.message?.trim().orEmpty()
                    notify(if (detail.isNotEmpty()) "删除失败：$detail" else "删除提供商失败，请重试", AppSnackbarType.Error)
                }
            }
        }
        dialogState.update { it.copy(showDelete = false, deleteTargetId = "", deleteTargetName = "") }
    }

    // 关闭删除弹窗（不删）。
    fun onDismissDelete() {
        dialogState.update { it.copy(showDelete = false) }
    }

    private val _pendingOpenProvider = MutableStateFlow<Provider?>(null)
    val pendingOpenProvider = _pendingOpenProvider.asStateFlow()

    fun onAddClick() = dialogState.update { it.copy(showTemplateSheet = true) }

    internal fun onTemplatePick(template: ProviderTemplate) {
        if (!dialogState.value.showTemplateSheet) return
        onDismissTemplate()
        val provider = Provider(
            id = UUID.randomUUID().toString(),
            name = template.defaultName,
            type = template.type,
            baseUrl = template.baseUrl,
            path = template.path.ifBlank { template.type.defaultPath },
            protocolConfig = template.initialProtocolConfig(),
        )
        viewModelScope.launch {
            try {
                providerRepo.upsert(provider)
                _pendingOpenProvider.value = provider
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "按模板创建提供商失败: template=${template.id}", e)
                val detail = e.message?.trim().orEmpty()
                notify(if (detail.isNotEmpty()) "创建失败：$detail" else "创建提供商失败，请重试", AppSnackbarType.Error)
            }
        }
    }

    fun onDismissTemplate() = dialogState.update { it.copy(showTemplateSheet = false) }

    fun onPendingOpenConsumed() {
        _pendingOpenProvider.value = null
    }

    private companion object {
        const val TAG = "ProviderViewModel"
    }
}

private data class DialogState(
    val showTemplateSheet: Boolean = false,
    val showDelete: Boolean = false,
    val deleteTargetId: String = "",
    val deleteTargetName: String = "",
)