package com.mine.mio.feature.preset

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.model.PresetEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 预设条目编辑 VM：草稿驻内存，返回即落库；marker 条目只读跳过保存
class PresetEntryViewModel(
    private val repository: PresetRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(PresetEntryUiState())
    val uiState: StateFlow<PresetEntryUiState> = _uiState.asStateFlow()

    private var seeded = false

    // 首帧兜底：详情页快照随路由送入、组合期一次种进（幂等）——转场首帧即终态；
    // load() 到场以库真值接管。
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

    // 加载条目草稿；先重置再填充，防旧草稿残留
    fun load(presetId: String, entryIndex: Int) = viewModelScope.launch {
        _uiState.value = PresetEntryUiState(presetId = presetId, entryIndex = entryIndex)
        val full = runCatching { repository.getById(presetId) }.getOrNull()
        val entry = full?.entries?.firstOrNull { it.entryIndex == entryIndex }
        if (entry == null) {
            _uiState.update { it.copy(loaded = true, exists = false) }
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

    fun onNameChange(name: String) = _uiState.update { it.copy(name = name) }

    fun onContentChange(content: String) = _uiState.update { it.copy(content = content) }

    fun onRoleChange(role: String) = _uiState.update { it.copy(role = role) }

    fun onPositionChange(position: Int) = _uiState.update { it.copy(injectionPosition = position) }

    fun onDepthTextChange(text: String) = _uiState.update { it.copy(injectionDepthText = text) }

    fun onOrderTextChange(text: String) = _uiState.update { it.copy(injectionOrderText = text) }

    // 保存：名称留空回落旧值；编辑器未覆盖的字段原值透传（整组回写）
    suspend fun save() {
        val draft = _uiState.value
        if (!draft.loaded || !draft.exists || draft.marker) return
        val full = repository.getById(draft.presetId) ?: return
        val index = full.entries.indexOfFirst { it.entryIndex == draft.entryIndex }
        if (index == -1) return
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
    }
}
