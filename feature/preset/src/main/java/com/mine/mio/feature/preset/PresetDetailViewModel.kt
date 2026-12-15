package com.mine.mio.feature.preset

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.core.model.TavernPreset
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 预设详情 VM（草稿语义）：改动驻内存，离开路径统一 saveIfDirty 整组落库。
class PresetDetailViewModel(
    private val repository: PresetRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(PresetDetailUiState())
    val uiState: StateFlow<PresetDetailUiState> = _uiState.asStateFlow()

    private var seeded = false

    fun seed(preset: TavernPreset) {
        if (seeded || _uiState.value.loaded) return
        seeded = true
        _uiState.value = PresetDetailUiState(
            presetId = preset.id,
            name = preset.name,
            entries = preset.entries,
            squashSystemMessages = preset.squashSystemMessages,
            loaded = true,
        )
    }

    fun entryOf(entryIndex: Int): PresetEntry? =
        _uiState.value.entries.firstOrNull { it.entryIndex == entryIndex }

    fun load(presetId: String) = viewModelScope.launch {
        if (_uiState.value.presetId != presetId) {
            _uiState.value = PresetDetailUiState(presetId = presetId)
        }
        val full = runCatching { repository.getById(presetId) }.getOrNull() ?: return@launch
        _uiState.value = PresetDetailUiState(
            presetId = full.id,
            name = full.name,
            entries = full.entries,
            squashSystemMessages = full.squashSystemMessages,
            loaded = true,
            dirty = false,
        )
    }

    fun onSquashChange(enabled: Boolean) = _uiState.update {
        it.copy(squashSystemMessages = enabled, dirty = true)
    }

    fun onNameChange(name: String) = _uiState.update { it.copy(name = name, dirty = true) }

    fun onToggleEntry(identifier: String, enabled: Boolean) = _uiState.update { state ->
        state.copy(
            entries = state.entries.map { if (it.identifier == identifier) it.copy(enabled = enabled) else it },
            dirty = true,
        )
    }

    fun onMountEntry(identifier: String) = _uiState.update { state ->
        val entries = state.entries.toMutableList()
        val index = entries.indexOfFirst { it.identifier == identifier }
        if (index == -1) return@update state
        val entry = entries.removeAt(index).copy(mounted = true, enabled = false)
        entries.add(0, entry)
        state.copy(entries = normalizeEntryOrder(entries), dirty = true)
    }

    fun onUnmountEntry(identifier: String) = _uiState.update { state ->
        val target = state.entries.firstOrNull { it.identifier == identifier } ?: return@update state
        if (target.systemPrompt) return@update state
        state.copy(
            entries = normalizeEntryOrder(
                state.entries.map { if (it.identifier == identifier) it.copy(mounted = false, enabled = false) else it },
            ),
            dirty = true,
        )
    }

    fun onDeleteEntry(identifier: String) = _uiState.update { state ->
        val target = state.entries.firstOrNull { it.identifier == identifier } ?: return@update state
        if (target.systemPrompt) return@update state
        state.copy(entries = normalizeEntryOrder(state.entries.filterNot { it.identifier == identifier }), dirty = true)
    }

    fun onMoveEntry(fromIndex: Int, toIndex: Int) = _uiState.update { state ->
        val mounted = state.mounted.toMutableList()
        if (fromIndex !in mounted.indices || toIndex !in mounted.indices || fromIndex == toIndex) {
            return@update state
        }
        mounted.add(toIndex, mounted.removeAt(fromIndex))
        state.copy(entries = normalizeEntryOrder(mounted + state.unmounted), dirty = true)
    }

    fun onCreateEntry() = _uiState.update { state ->
        val identifier = UUID.randomUUID().toString()
        val entry = PresetEntry(
            entryIndex = state.entries.size,
            identifier = identifier,
            name = "新建条目",
            enabled = false,
            mounted = true,
        )
        state.copy(entries = normalizeEntryOrder(state.entries + entry), dirty = true)
    }

    suspend fun saveIfDirty() {
        val state = _uiState.value
        if (!state.loaded || !state.dirty) return
        repository.upsert(
            TavernPreset(
                id = state.presetId,
                name = state.name.trim(),
                squashSystemMessages = state.squashSystemMessages,
                entries = state.entries,
            ),
        )
        _uiState.update { it.copy(dirty = false) }
    }

    private fun normalizeEntryOrder(entries: List<PresetEntry>): List<PresetEntry> =
        (entries.filter { it.mounted } + entries.filterNot { it.mounted })
            .mapIndexed { index, entry -> entry.copy(entryIndex = index) }
}
