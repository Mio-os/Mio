package com.mine.minechat.feature.worldbook

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.core.model.WorldBookEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

// 世界书详情页 VM：名称走本地草稿，条目操作走「完整聚合 → 改 entries → upsert」。
class WorldBookDetailViewModel(
    private val worldBookRepo: WorldBookRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(WorldBookDetailUiState())
    val uiState: StateFlow<WorldBookDetailUiState> = _uiState.asStateFlow()
    // 串行化条目写库（拖拽落盘 / 启停 / 删除 / 新建），避免连续操作并发读旧快照互覆。
    private val writeLock = Mutex()

    // 进页加载完整聚合；bookId 变化才重置，同书重进保留旧数据避免列表瞬空跳动。
    fun load(bookId: String) = viewModelScope.launch {
        if (_uiState.value.bookId != bookId) {
            _uiState.value = WorldBookDetailUiState(bookId = bookId)
        }
        val book = worldBookRepo.getById(bookId) ?: return@launch
        _uiState.value = WorldBookDetailUiState(
            bookId = book.id,
            name = book.name,
            entries = book.entries.toDisplay(),
            fullEntries = book.entries,
            loaded = true,
        )
    }

    private var seeded = false

    // 首帧兜底：列表页快照随路由送入、组合期一次种进（幂等）——转场首帧即终态；
    // load() 到场以库真值接管。
    fun seed(book: WorldBook) {
        if (seeded || _uiState.value.loaded) return
        seeded = true
        _uiState.value = WorldBookDetailUiState(
            bookId = book.id,
            name = book.name,
            entries = book.entries.toDisplay(),
            fullEntries = book.entries,
            loaded = true,
        )
    }

    // 全文条目按 id 取（行点击携整条目出页用）。
    fun entryOf(entryId: String): WorldBookEntry? =
        _uiState.value.fullEntries.firstOrNull { it.entryId == entryId }

    fun onNameChange(name: String) = _uiState.update { it.copy(name = name, dirty = true) }

    // 头部草稿冲刷：任何离开路径前调用，无改动则跳过。
    suspend fun saveIfDirty() {
        val s = _uiState.value
        if (!s.dirty || s.bookId.isBlank()) return
        val full = worldBookRepo.getById(s.bookId) ?: return
        worldBookRepo.upsert(full.copy(name = s.name))
        _uiState.update { it.copy(dirty = false) }
    }

    // 条目启停（卡片 Switch）。
    fun onToggleEntry(entryId: String, enabled: Boolean) = viewModelScope.launch {
        mutateEntries { entries ->
            entries.map { if (it.entryId == entryId) it.copy(enabled = enabled) else it }
        }
    }

    // 删除条目（左滑）。
    fun onDeleteEntry(entryId: String) = viewModelScope.launch {
        mutateEntries { entries -> entries.filterNot { it.entryId == entryId } }
    }

    // 新建空条目（排序值 = 现有最大 + 1），onCreated 回传 entryId 供跳转编辑。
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

    // 拖拽过程：仅本地换序跟手，不落库。
    fun onMove(fromIndex: Int, toIndex: Int) = _uiState.update { s ->
        val list = s.entries.toMutableList()
        if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return@update s
        list.add(toIndex, list.removeAt(fromIndex))
        s.copy(entries = list)
    }

    // 拖拽结束：串行按当前 UI 顺序重写 sortOrder=下标 落库。
    fun onDragFinished() = viewModelScope.launch {
        writeLock.withLock {
            val s = _uiState.value
            if (s.bookId.isBlank()) return@withLock
            val targetIds = s.entries.map { it.entryId }
            val full = worldBookRepo.getById(s.bookId) ?: return@withLock
            val byId = full.entries.associateBy { it.entryId }
            val reordered = targetIds.mapIndexedNotNull { index, id ->
                byId[id]?.copy(sortOrder = index)
            }
            // 顺序未变则跳过无谓写库
            if (reordered == full.entries) return@withLock
            worldBookRepo.upsert(full.copy(entries = reordered))
            _uiState.update { current ->
                if (current.entries.map { it.entryId } != targetIds) {
                    current.copy(fullEntries = reordered)
                } else {
                    current.copy(
                        entries = current.entries.mapIndexed { index, row -> row.copy(sortOrder = index) },
                        fullEntries = reordered,
                    )
                }
            }
        }
    }

    // 条目级变更统一通道：完整聚合 → transform → upsert → 刷新展示列表。
    private suspend fun mutateEntries(transform: (List<WorldBookEntry>) -> List<WorldBookEntry>) = writeLock.withLock {
        val s = _uiState.value
        if (s.bookId.isBlank()) return@withLock
        val full = worldBookRepo.getById(s.bookId) ?: return@withLock
        val updated = transform(full.entries)
        worldBookRepo.upsert(full.copy(entries = updated))
        _uiState.update { it.copy(entries = updated.toDisplay(), fullEntries = updated) }
    }

    // 领域条目 → 展示行（sortOrder 升序）。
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
