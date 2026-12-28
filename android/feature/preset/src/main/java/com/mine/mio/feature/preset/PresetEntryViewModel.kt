package com.mine.mio.feature.preset

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.model.PresetEntry
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 预设条目编辑 VM：草稿驻内存，返回即落库；marker 条目只读跳过保存；读写异常受控回显不崩退。
class PresetEntryViewModel(
    private val repository: PresetRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(PresetEntryUiState())
    val uiState: StateFlow<PresetEntryUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<AppSnackbarNotice>(extraBufferCapacity = 4)
    val events: SharedFlow<AppSnackbarNotice> = _events.asSharedFlow()

    private var seeded = false
    private var dirty = false
    private var editRevision = 0L

    private fun notifyError(message: String) {
        _events.tryEmit(AppSnackbarNotice(message, AppSnackbarType.Error))
    }

    // 首帧兜底：详情页快照随路由送入、组合期一次种进（幂等）——转场首帧即终态；
    // load() 到场时仅在未脏状态下以库真值接管。
    fun seed(presetId: String, entryIndex: Int, entry: PresetEntry) {
        if (seeded || _uiState.value.loaded) return
        seeded = true
        _uiState.value = PresetEntryUiState(
            loaded = true,
            exists = true,
            presetId = presetId,
            entryIndex = entryIndex,
            identifier = entry.identifier,
            marker = entry.marker,
            name = entry.name,
            content = entry.content,
            role = entry.role,
            injectionPosition = entry.injectionPosition ?: 0,
            injectionDepthText = (entry.injectionDepth ?: 4).toString(),
            injectionOrderText = (entry.injectionOrder ?: 100).toString(),
        )
    }

    // 加载条目草稿：同目标保留 seed() 与脏编辑不清空；换目标才重置再填充。
    fun load(presetId: String, entryIndex: Int) = viewModelScope.launch {
        val current = _uiState.value
        val sameTarget = current.presetId == presetId && current.entryIndex == entryIndex
        if (sameTarget && dirty) return@launch
        if (!sameTarget) {
            seeded = false
            dirty = false
            editRevision = 0L
            _uiState.value = PresetEntryUiState(presetId = presetId, entryIndex = entryIndex)
        }
        var loadFailed = false
        val full = guardedPresetCall(TAG, "load(presetId=$presetId,entryIndex=$entryIndex)", { e ->
            loadFailed = true
            val msg = formatPresetError(e, "读取预设条目失败")
            _uiState.update { it.copy(loaded = true, exists = false, errorMessage = msg) }
            notifyError(msg)
            null
        }) {
            repository.getById(presetId)
        }
        if (loadFailed) return@launch
        val latest = _uiState.value
        if (latest.presetId != presetId || latest.entryIndex != entryIndex || dirty) return@launch
        val entry = full?.entries?.firstOrNull { it.entryIndex == entryIndex }
        if (entry == null) {
            _uiState.update { it.copy(loaded = true, exists = false, errorMessage = null) }
            return@launch
        }
        _uiState.value = PresetEntryUiState(
            loaded = true,
            exists = true,
            presetId = presetId,
            entryIndex = entryIndex,
            identifier = entry.identifier,
            marker = entry.marker,
            name = entry.name,
            content = entry.content,
            role = entry.role,
            injectionPosition = entry.injectionPosition ?: 0,
            injectionDepthText = (entry.injectionDepth ?: 4).toString(),
            injectionOrderText = (entry.injectionOrder ?: 100).toString(),
        )
    }

    fun onNameChange(name: String) {
        dirty = true
        editRevision += 1
        _uiState.update { it.copy(name = name, errorMessage = null) }
    }

    fun onContentChange(content: String) {
        dirty = true
        editRevision += 1
        _uiState.update { it.copy(content = content, errorMessage = null) }
    }

    fun onRoleChange(role: String) {
        dirty = true
        editRevision += 1
        _uiState.update { it.copy(role = role, errorMessage = null) }
    }

    fun onPositionChange(position: Int) {
        dirty = true
        editRevision += 1
        _uiState.update { it.copy(injectionPosition = position, errorMessage = null) }
    }

    fun onDepthTextChange(text: String) {
        dirty = true
        editRevision += 1
        _uiState.update { it.copy(injectionDepthText = text, errorMessage = null) }
    }

    fun onOrderTextChange(text: String) {
        dirty = true
        editRevision += 1
        _uiState.update { it.copy(injectionOrderText = text, errorMessage = null) }
    }

    // 保存：名称留空回落旧值；编辑器未覆盖的字段原值透传（整组回写）；失败返回 false 不崩退。
    suspend fun save(): Boolean {
        val draft = _uiState.value
        if (!draft.loaded || !draft.exists || draft.marker) return true
        val savedRevision = editRevision
        return guardedPresetCall(TAG, "save(presetId=${draft.presetId},entryIndex=${draft.entryIndex})", { e ->
            val msg = formatPresetError(e, "保存预设条目失败")
            _uiState.update { it.copy(errorMessage = msg) }
            notifyError(msg)
            false
        }) {
            val full = repository.getById(draft.presetId) ?: return@guardedPresetCall true
            val index = full.entries.indexOfFirst { it.entryIndex == draft.entryIndex }
            if (index == -1) return@guardedPresetCall true
            val old = full.entries[index]
            val updated = old.copy(
                name = draft.name.trim().ifBlank { old.name },
                content = draft.content,
                role = draft.role,
                injectionPosition = draft.injectionPosition,
                injectionDepth = draft.injectionDepthText.trim().toIntOrNull(),
                injectionOrder = draft.injectionOrderText.trim().toIntOrNull(),
            )
            repository.upsert(
                full.copy(entries = full.entries.mapIndexed { i, entry -> if (i == index) updated else entry }),
            )
            val stillDirty = editRevision != savedRevision
            if (!stillDirty) {
                dirty = false
            }
            _uiState.update { it.copy(errorMessage = null) }
            !stillDirty
        }
    }

    private companion object {
        const val TAG = "PresetEntryViewModel"
    }
}
