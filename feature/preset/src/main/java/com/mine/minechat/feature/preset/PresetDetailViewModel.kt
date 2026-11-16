package com.mine.minechat.feature.preset

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.domain.repository.RegexGroupRepository
import com.mine.minechat.core.model.toggleGroupBinding
import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.TavernPreset
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.UUID

// 预设详情 VM（草稿语义）：改动驻内存，离开路径统一 saveIfDirty 整组落库
class PresetDetailViewModel(
    private val repository: PresetRepository,
    private val regexRepository: RegexRepository,
    regexGroups: RegexGroupRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(PresetDetailUiState())
    val uiState: StateFlow<PresetDetailUiState> = _uiState.asStateFlow()

    val regexGroupOptions = regexGroups.groupsWithCount.map { groups -> groups.filter { it.ownerAssistantId == null } }

    private var seeded = false

    // 首帧兜底：列表页快照随路由送入、组合期一次种进（幂等）——转场首帧即终态；
    // regexCount 订阅与 load() 到场以库真值接管。
    fun seed(preset: TavernPreset) {
        if (seeded || _uiState.value.loaded) return
        seeded = true
        _uiState.value = PresetDetailUiState(
            presetId = preset.id,
            name = preset.name,
            entries = preset.entries,
            regexGroupIds = preset.regexGroupIds,
            loaded = true,
        )
    }

    // 全文条目按下标取（行点击携整条目出页用）。
    fun entryOf(entryIndex: Int): PresetEntry? =
        _uiState.value.entries.firstOrNull { it.entryIndex == entryIndex }

    // 内置正则计数收集任务
    private var regexCountJob: Job? = null

    // 加载整组聚合：presetId 变化才先重置再填充，同预设重进不清空
    fun load(presetId: String) = viewModelScope.launch {
        if (_uiState.value.presetId != presetId) {
            _uiState.value = PresetDetailUiState(presetId = presetId)
        }
        regexCountJob?.cancel()
        regexCountJob = viewModelScope.launch {
            regexRepository.observeByPreset(presetId).collect { list ->
                _uiState.update { it.copy(regexCount = list.size) }
            }
        }
        val full = repository.getById(presetId) ?: return@launch
        // 原子 update：保留计数收集器已写入的 regexCount
        _uiState.update { current ->
            PresetDetailUiState(
                presetId = full.id,
                name = full.name,
                entries = full.entries,
                regexCount = current.regexCount,
                regexGroupIds = full.regexGroupIds,
                loaded = true,
                dirty = false,
            )
        }
    }

    fun onToggleRegexGroup(id: String) = _uiState.update {
        it.copy(regexGroupIds = it.regexGroupIds.toggleGroupBinding(id), regexGroupsDirty = true, dirty = true)
    }

    fun onNameChange(name: String) = _uiState.update { it.copy(name = name, dirty = true) }


    // 条目启停开关（仅 enabled 字段）
    fun onToggleEntry(identifier: String, enabled: Boolean) = _uiState.update { state ->
        state.copy(
            entries = state.entries.map { if (it.identifier == identifier) it.copy(enabled = enabled) else it },
            dirty = true,
        )
    }

    // 挂载：移到已挂载区头部 + enabled=false
    fun onMountEntry(identifier: String) = _uiState.update { state ->
        val entries = state.entries.toMutableList()
        val index = entries.indexOfFirst { it.identifier == identifier }
        if (index == -1) return@update state
        val entry = entries.removeAt(index).copy(mounted = true, enabled = false)
        entries.add(0, entry) // 归一后挂载组在前 → index 0 即挂载区头部
        state.copy(entries = normalizeEntryOrder(entries), dirty = true)
    }

    // 取消挂载：systemPrompt 条目不可卸载；落到未挂载区尾部 + enabled=false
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

    // 删除条目：systemPrompt 条目不可删
    fun onDeleteEntry(identifier: String) = _uiState.update { state ->
        val target = state.entries.firstOrNull { it.identifier == identifier } ?: return@update state
        if (target.systemPrompt) return@update state
        state.copy(entries = normalizeEntryOrder(state.entries.filterNot { it.identifier == identifier }), dirty = true)
    }

    // 拖拽重排：from/to 为挂载区相对下标，越界忽略；未挂载区不参与排序
    fun onMoveEntry(fromIndex: Int, toIndex: Int) = _uiState.update { state ->
        val mounted = state.mounted.toMutableList()
        if (fromIndex !in mounted.indices || toIndex !in mounted.indices || fromIndex == toIndex) {
            return@update state
        }
        mounted.add(toIndex, mounted.removeAt(fromIndex))
        state.copy(entries = normalizeEntryOrder(mounted + state.unmounted), dirty = true)
    }

    // 新建自定义条目：追加到挂载区尾部；identifier = 裸 UUID（对齐 ST，不会命中保留词表）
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

    // 脏则整组落库（名称 trim）；所有离开路径先冲刷再走
    suspend fun saveIfDirty() {
        val state = _uiState.value
        if (!state.loaded || !state.dirty) return
        repository.upsert(
            TavernPreset(
                id = state.presetId,
                name = state.name.trim(),
                regexGroupIds = if (state.regexGroupsDirty) state.regexGroupIds
                    else repository.getById(state.presetId)?.regexGroupIds.orEmpty(),
                entries = state.entries,
            ),
        )
        _uiState.update { it.copy(dirty = false, regexGroupsDirty = false) }
    }

    // 归一：挂载在前 + 未挂载在后，entryIndex 重排 0..n-1
    private fun normalizeEntryOrder(entries: List<PresetEntry>): List<PresetEntry> =
        (entries.filter { it.mounted } + entries.filterNot { it.mounted })
            .mapIndexed { index, entry -> entry.copy(entryIndex = index) }
}
