package com.mine.minechat.feature.preset

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.PresetModelParams
import com.mine.minechat.core.model.TavernPreset
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * 预设详情 VM（对齐 MR PresetDetailVM 草稿语义）：
 * 挂载/取消/删除/排序/开关全部只改内存 entries，离开路径统一 [saveIfDirty]
 * 一次性 upsert 整组聚合（仓库 upsert = 头+明细原子重建，禁止只带头字段）。
 * 内置正则在独立表（不进草稿）——本 VM 只观察条数供配置页签入口卡展示，
 * CRUD 由 feature/regex 的预设级页面自理。
 */
class PresetDetailViewModel(
    private val repository: PresetRepository,
    private val regexRepository: RegexRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(PresetDetailUiState())
    val uiState: StateFlow<PresetDetailUiState> = _uiState.asStateFlow()

    /** 内置正则计数收集任务（切换 presetId 时先取消旧流）。 */
    private var regexCountJob: Job? = null

    /**
     * 加载整组聚合。presetId 变化才先重置再填充（防旧草稿残留）；
     * 同预设重进（从条目编辑返回）不得清空——列表瞬空会把 SaveableStateHolder
     * 恢复的滚动位置夹回顶部，保留旧数据原地静默刷新（条目有 key，替换后位置不动）。
     */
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
        // 原子 update：保留计数收集器可能已写入的 regexCount，不与之互相覆盖
        _uiState.update { current ->
            PresetDetailUiState(
                presetId = full.id,
                name = full.name,
                isDefault = full.isDefault,
                params = full.modelParams,
                entries = full.entries,
                regexCount = current.regexCount,
                loaded = true,
                dirty = false,
            )
        }
    }

    fun onNameChange(name: String) = _uiState.update { it.copy(name = name, dirty = true) }

    fun onParamsChange(params: PresetModelParams) = _uiState.update { it.copy(params = params, dirty = true) }

    /** 条目启停开关（挂载列表内的 Switch，仅 enabled 字段）。 */
    fun onToggleEntry(identifier: String, enabled: Boolean) = _uiState.update { state ->
        state.copy(
            entries = state.entries.map { if (it.identifier == identifier) it.copy(enabled = enabled) else it },
            dirty = true,
        )
    }

    /** 挂载：移到已挂载区头部 + enabled=false（对齐 MR mountEntry）。 */
    fun onMountEntry(identifier: String) = _uiState.update { state ->
        val entries = state.entries.toMutableList()
        val index = entries.indexOfFirst { it.identifier == identifier }
        if (index == -1) return@update state
        val entry = entries.removeAt(index).copy(mounted = true, enabled = false)
        entries.add(0, entry) // 归一后挂载组在前 → index 0 即挂载区头部
        state.copy(entries = normalizeEntryOrder(entries), dirty = true)
    }

    /** 取消挂载：systemPrompt 条目不可卸载（对齐 MR 守卫）；落到未挂载区尾部 + enabled=false。 */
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

    /** 删除条目：systemPrompt 条目不可删（对齐 MR 守卫）。 */
    fun onDeleteEntry(identifier: String) = _uiState.update { state ->
        val target = state.entries.firstOrNull { it.identifier == identifier } ?: return@update state
        if (target.systemPrompt) return@update state
        state.copy(entries = normalizeEntryOrder(state.entries.filterNot { it.identifier == identifier }), dirty = true)
    }

    /**
     * 拖拽重排：from/to 均为「挂载区相对下标」（由 UI 用 key 解析），越界忽略。
     * 未挂载区不参与排序（对齐 MR：仅挂载列表可拖）。
     */
    fun onMoveEntry(fromIndex: Int, toIndex: Int) = _uiState.update { state ->
        val mounted = state.mounted.toMutableList()
        if (fromIndex !in mounted.indices || toIndex !in mounted.indices || fromIndex == toIndex) {
            return@update state
        }
        mounted.add(toIndex, mounted.removeAt(fromIndex))
        state.copy(entries = normalizeEntryOrder(mounted + state.unmounted), dirty = true)
    }

    /**
     * 新建自定义条目：「新建条目」+ enabled=false，追加到挂载区尾部；不导航（UI 滚动到末尾）。
     *
     * `identifier` = 本机签发的**裸 UUID**，对齐 ST 原生行为：
     * `PromptManager.handleNewPrompt` 给自建 prompt 的 identifier 就是 `getUuidv4()`，无任何前缀
     * （core/PromptManager.js:622）；补全缺失身份同款（同文件 :1023 `identifier ?? getUuidv4()`）。
     *
     * 裸 UUID 不可能命中 ST 保留词表（main / jailbreak / chatHistory… 皆固定小写词）⇒ 组装时恒走
     * 「普通注入块」分支（PresetExpander：非 marker、非 chatHistory → 注入自身 content），不会被误当槽位。
     */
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

    /** 脏则整组落库（名称 trim）；所有离开路径（返回/进条目编辑）先冲刷再走。 */
    suspend fun saveIfDirty() {
        val state = _uiState.value
        if (!state.loaded || !state.dirty) return
        repository.upsert(
            TavernPreset(
                id = state.presetId,
                name = state.name.trim(),
                isDefault = state.isDefault,
                modelParams = state.params,
                entries = state.entries,
            ),
        )
        _uiState.update { it.copy(dirty = false) }
    }

    /** 归一：挂载在前 + 未挂载在后，entryIndex 重排 0..n-1（对齐 MR normalizeEntryOrder）。 */
    private fun normalizeEntryOrder(entries: List<PresetEntry>): List<PresetEntry> =
        (entries.filter { it.mounted } + entries.filterNot { it.mounted })
            .mapIndexed { index, entry -> entry.copy(entryIndex = index) }
}
