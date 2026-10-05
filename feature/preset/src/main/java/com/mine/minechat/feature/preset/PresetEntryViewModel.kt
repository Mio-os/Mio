package com.mine.minechat.feature.preset

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.PresetRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 预设条目编辑 VM（对齐 MR PresetEntryDetailScreen 保存语义）：
 * 草稿驻内存，返回路径 save() 无条件落库；marker 条目整体跳过保存（只读）。
 * 整组聚合 upsert 纪律——getById 取全量后仅替换目标条目再整组回写
 * （仓库 upsert = 头+明细原子重建，禁止只带头字段）。
 */
class PresetEntryViewModel(
    private val repository: PresetRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(PresetEntryUiState())
    val uiState: StateFlow<PresetEntryUiState> = _uiState.asStateFlow()

    /** 加载条目草稿；先重置再填充，防止切换条目时旧草稿残留。 */
    fun load(presetId: String, entryIndex: Int) = viewModelScope.launch {
        _uiState.value = PresetEntryUiState(presetId = presetId, entryIndex = entryIndex)
        val full = repository.getById(presetId)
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

    /**
     * 保存：名称留空回落旧值；enabled/mounted/systemPrompt/marker 原样透传（编辑器无这些字段）；
     * forbidOverrides/injectionTrigger 管线不消费、UI 不露出 → 原值透传（仅导入导出往返保真）。
     */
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
