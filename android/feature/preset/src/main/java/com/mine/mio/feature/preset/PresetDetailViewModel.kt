package com.mine.mio.feature.preset

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.core.model.TavernPreset
import java.util.UUID
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 预设详情 VM（草稿语义）：改动驻内存，离开路径统一 saveIfDirty 整组落库；读写异常受控回显不崩退。
class PresetDetailViewModel(
    private val repository: PresetRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(PresetDetailUiState())
    val uiState: StateFlow<PresetDetailUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<AppSnackbarNotice>(extraBufferCapacity = 4)
    val events: SharedFlow<AppSnackbarNotice> = _events.asSharedFlow()

    private var seeded = false
    private var editRevision = 0L

    private fun notifyError(message: String) {
        _events.tryEmit(AppSnackbarNotice(message, AppSnackbarType.Error))
    }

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
        val current = _uiState.value
        if (current.presetId == presetId && current.dirty) return@launch
        if (current.presetId != presetId) {
            seeded = false
            editRevision = 0L
            _uiState.value = PresetDetailUiState(presetId = presetId)
        }
        val full = guardedPresetCall(TAG, "load(presetId=$presetId)", { e ->
            val msg = formatPresetError(e, "读取预设失败")
            _uiState.update { it.copy(errorMessage = msg) }
            notifyError(msg)
            null
        }) {
            repository.getById(presetId)
        } ?: return@launch
        val latest = _uiState.value
        if (latest.presetId != presetId || latest.dirty) return@launch
        _uiState.value = PresetDetailUiState(
            presetId = full.id,
            name = full.name,
            entries = full.entries,
            squashSystemMessages = full.squashSystemMessages,
            loaded = true,
            dirty = false,
            errorMessage = null,
        )
    }

    fun onSquashChange(enabled: Boolean) {
        editRevision += 1
        _uiState.update {
            it.copy(squashSystemMessages = enabled, dirty = true, errorMessage = null)
        }
    }

    fun onNameChange(name: String) {
        editRevision += 1
        _uiState.update {
            it.copy(name = name, dirty = true, errorMessage = null)
        }
    }

    fun onToggleEntry(identifier: String, enabled: Boolean) {
        editRevision += 1
        _uiState.update { state ->
            state.copy(
                entries = state.entries.map { if (it.identifier == identifier) it.copy(enabled = enabled) else it },
                dirty = true,
                errorMessage = null,
            )
        }
    }

    fun onMountEntry(identifier: String) = _uiState.update { state ->
        val entries = state.entries.toMutableList()
        val index = entries.indexOfFirst { it.identifier == identifier }
        if (index == -1) return@update state
        editRevision += 1
        val entry = entries.removeAt(index).copy(mounted = true, enabled = false)
        entries.add(0, entry)
        state.copy(entries = normalizeEntryOrder(entries), dirty = true, errorMessage = null)
    }

    fun onUnmountEntry(identifier: String) = _uiState.update { state ->
        val target = state.entries.firstOrNull { it.identifier == identifier } ?: return@update state
        if (target.systemPrompt) return@update state
        editRevision += 1
        state.copy(
            entries = normalizeEntryOrder(
                state.entries.map { if (it.identifier == identifier) it.copy(mounted = false, enabled = false) else it },
            ),
            dirty = true,
            errorMessage = null,
        )
    }

    fun onDeleteEntry(identifier: String) = _uiState.update { state ->
        val target = state.entries.firstOrNull { it.identifier == identifier } ?: return@update state
        if (target.systemPrompt) return@update state
        editRevision += 1
        state.copy(
            entries = normalizeEntryOrder(state.entries.filterNot { it.identifier == identifier }),
            dirty = true,
            errorMessage = null,
        )
    }

    fun onMoveEntry(fromIndex: Int, toIndex: Int) = _uiState.update { state ->
        val mounted = state.mounted.toMutableList()
        if (fromIndex !in mounted.indices || toIndex !in mounted.indices || fromIndex == toIndex) {
            return@update state
        }
        editRevision += 1
        mounted.add(toIndex, mounted.removeAt(fromIndex))
        state.copy(entries = normalizeEntryOrder(mounted + state.unmounted), dirty = true, errorMessage = null)
    }

    fun onCreateEntry() {
        editRevision += 1
        _uiState.update { state ->
            val identifier = UUID.randomUUID().toString()
            val entry = PresetEntry(
                entryIndex = state.entries.size,
                identifier = identifier,
                name = "新建条目",
                enabled = false,
                mounted = true,
            )
            state.copy(entries = normalizeEntryOrder(state.entries + entry), dirty = true, errorMessage = null)
        }
    }

    // 脏草稿整组落库：true = 已落库或无需保存；false = 校验不通过或写库失败（保留脏态与错误提示，不崩退）。
    suspend fun saveIfDirty(): Boolean {
        val state = _uiState.value
        if (!state.loaded || !state.dirty) return true
        val trimmedName = state.name.trim()
        if (trimmedName.isEmpty()) {
            val msg = ERR_PRESET_NAME_REQUIRED
            _uiState.update { it.copy(errorMessage = msg) }
            notifyError(msg)
            return false
        }
        val savedRevision = editRevision
        return guardedPresetCall(TAG, "saveIfDirty(presetId=${state.presetId})", { e ->
            val msg = formatPresetError(e, "保存预设失败")
            _uiState.update { it.copy(errorMessage = msg) }
            notifyError(msg)
            false
        }) {
            repository.upsert(
                TavernPreset(
                    id = state.presetId,
                    name = trimmedName,
                    squashSystemMessages = state.squashSystemMessages,
                    entries = state.entries,
                ),
            )
            val stillDirty = editRevision != savedRevision
            _uiState.update {
                it.copy(
                    dirty = stillDirty,
                    errorMessage = null,
                )
            }
            !stillDirty
        }
    }

    private fun normalizeEntryOrder(entries: List<PresetEntry>): List<PresetEntry> =
        (entries.filter { it.mounted } + entries.filterNot { it.mounted })
            .mapIndexed { index, entry -> entry.copy(entryIndex = index) }

    private companion object {
        const val TAG = "PresetDetailViewModel"
        const val ERR_PRESET_NAME_REQUIRED = "请填写预设名称"
    }
}
