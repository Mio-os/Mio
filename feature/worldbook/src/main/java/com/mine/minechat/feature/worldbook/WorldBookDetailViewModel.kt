package com.mine.minechat.feature.worldbook

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.model.WorldBookEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * 世界书详情页 VM：头部（名称）走本地草稿 + 离开时冲刷；
 * 条目级操作一律「getById 完整聚合 → 改 entries → upsert 原子重建」，
 * 严禁用页面头部数据直接 upsert（entries 为空会清空全部条目）。
 * 书级总开关已退役：不再读写 enabled（休眠字段随聚合原样透传）。
 */
class WorldBookDetailViewModel(
    private val worldBookRepo: WorldBookRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(WorldBookDetailUiState())
    val uiState: StateFlow<WorldBookDetailUiState> = _uiState.asStateFlow()

    /**
     * 进页加载完整聚合。bookId 变化才先重置再取数（规避上一本书残影）；
     * 同书重进（从条目编辑返回）不得清空——列表瞬空会把 SaveableStateHolder
     * 恢复的滚动位置夹回顶部，保留旧数据原地静默刷新（条目有 key，替换后位置不动）。
     */
    fun load(bookId: String) = viewModelScope.launch {
        if (_uiState.value.bookId != bookId) {
            _uiState.value = WorldBookDetailUiState(bookId = bookId)
        }
        val book = worldBookRepo.getById(bookId) ?: return@launch
        _uiState.value = WorldBookDetailUiState(
            bookId = book.id,
            name = book.name,
            entries = book.entries.toDisplay(),
            loaded = true,
        )
    }

    fun onNameChange(name: String) = _uiState.update { it.copy(name = name, dirty = true) }

    /** 头部草稿冲刷：任何离开路径（返回 / 进条目编辑）前调用，无改动则跳过。 */
    suspend fun saveIfDirty() {
        val s = _uiState.value
        if (!s.dirty || s.bookId.isBlank()) return
        val full = worldBookRepo.getById(s.bookId) ?: return
        worldBookRepo.upsert(full.copy(name = s.name))
        _uiState.update { it.copy(dirty = false) }
    }

    /** 条目启停（卡片 Switch）。 */
    fun onToggleEntry(entryId: String, enabled: Boolean) = viewModelScope.launch {
        mutateEntries { entries ->
            entries.map { if (it.entryId == entryId) it.copy(enabled = enabled) else it }
        }
    }

    /** 删除条目（左滑）。 */
    fun onDeleteEntry(entryId: String) = viewModelScope.launch {
        mutateEntries { entries -> entries.filterNot { it.entryId == entryId } }
    }

    /** 新建空条目（排序值 = 现有最大 + 1，空书取默认 100），onCreated 回传 entryId 供跳转编辑。 */
    suspend fun onCreateEntry(onCreated: (String) -> Unit = {}) {
        val entryId = UUID.randomUUID().toString()
        mutateEntries { entries ->
            entries + WorldBookEntry(
                entryId = entryId,
                sortOrder = (entries.maxOfOrNull { it.sortOrder } ?: 99) + 1,
            )
        }
        onCreated(entryId)
    }

    /** 拖拽过程：仅本地即时换序（UI 跟手），不落库。 */
    fun onMove(fromIndex: Int, toIndex: Int) = _uiState.update { s ->
        val list = s.entries.toMutableList()
        if (fromIndex !in list.indices || toIndex !in list.indices) return@update s
        list.add(toIndex, list.removeAt(fromIndex))
        s.copy(entries = list)
    }

    /** 拖拽结束：按当前 UI 顺序全量重写 sortOrder=下标 落库（对齐 ST insertion_order 语义）。 */
    fun onDragFinished() = viewModelScope.launch {
        val s = _uiState.value
        if (s.bookId.isBlank()) return@launch
        val full = worldBookRepo.getById(s.bookId) ?: return@launch
        val byId = full.entries.associateBy { it.entryId }
        val reordered = s.entries.mapIndexedNotNull { index, item ->
            byId[item.entryId]?.copy(sortOrder = index)
        }
        // 顺序与 sortOrder 均未变（拖回原位 / 误触发）→ 跳过无谓写库
        if (reordered == full.entries) return@launch
        worldBookRepo.upsert(full.copy(entries = reordered))
        _uiState.update {
            it.copy(entries = it.entries.mapIndexed { index, row -> row.copy(sortOrder = index) })
        }
    }

    /** 条目级变更统一通道：完整聚合 → transform → upsert → 刷新展示列表。 */
    private suspend fun mutateEntries(transform: (List<WorldBookEntry>) -> List<WorldBookEntry>) {
        val s = _uiState.value
        if (s.bookId.isBlank()) return
        val full = worldBookRepo.getById(s.bookId) ?: return
        val updated = transform(full.entries)
        worldBookRepo.upsert(full.copy(entries = updated))
        _uiState.update { it.copy(entries = updated.toDisplay()) }
    }

    /** 领域条目 → 展示行（sortOrder 升序）。 */
    private fun List<WorldBookEntry>.toDisplay() = sortedBy { it.sortOrder }.map {
        WorldBookEntryListItem(
            entryId = it.entryId,
            title = it.title,
            keyCount = it.keys.size,
            constant = it.constant,
            sortOrder = it.sortOrder,
            enabled = it.enabled,
        )
    }
}
