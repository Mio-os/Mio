package com.mine.minechat.feature.worldbook

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.model.WorldBookEntry
import com.mine.minechat.core.model.WorldInfoPosition
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 世界书条目编辑页 VM：编辑全程只改本地草稿，返回即 save() 落库，无保存按钮。
class WorldBookEntryViewModel(
    private val worldBookRepo: WorldBookRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(WorldBookEntryUiState())
    val uiState: StateFlow<WorldBookEntryUiState> = _uiState.asStateFlow()

    private var seeded = false

    // 「已从库加载过哪一条」——只用于免疫重复 load，不参与 UI。
    //
    // ⚠ 为什么要单独一个字段而不是看 uiState.loaded（2026-11-14，输入框放大接入暴露）：
    // 本页会被「进全屏编辑器再返回」重建 Composition，LaunchedEffect(bookId, entryId) 随之重跑。
    // 若无条件重置，编辑器里改好但还没落库的草稿（用户并未离开本页 ⇒ save() 未触发）
    // 会被清成库里旧值 —— 表现就是「返回后条目内容空了 / 没更新」。
    // 但也不能用 uiState.loaded 当门：seed() 灌完快照就已 loaded=true，
    // 那会挡掉「load() 到场以库真值接管」这个原有设计。故用独立字段。
    private var loadedFor: Pair<String, String>? = null

    // 首帧兜底：详情页快照随路由送入、组合期一次种进（幂等）——转场首帧即终态；
    // load() 到场以库真值接管。
    fun seed(bookId: String, entry: WorldBookEntry) {
        if (seeded || _uiState.value.loaded) return
        seeded = true
        _uiState.value = WorldBookEntryUiState(
            loaded = true,
            exists = true,
            bookId = bookId,
            entryId = entry.entryId,
            title = entry.title,
            keysText = entry.keys.joinToString("\n"),
            keysecondaryText = entry.keysecondary.joinToString("\n"),
            content = entry.content,
            constant = entry.constant,
            selective = entry.selective,
            selectiveLogic = entry.selectiveLogic,
            caseSensitive = entry.caseSensitive,
            matchWholeWords = entry.matchWholeWords,
            positionCode = entry.position.code,
            depthText = entry.depth.toString(),
            role = entry.role,
            sortOrderText = entry.sortOrder.toString(),
            probabilityText = entry.probability.toString(),
            useProbability = entry.useProbability,
        )
    }

    // 进页加载：先重置再灌草稿，避免上一条目残影。
    //
    // ⚠ 幂等门（2026-11-14，输入框放大接入暴露）：同一条目已加载过就直接返回。
    // 本页会被「进全屏编辑器再返回」重建 Composition，LaunchedEffect(bookId, entryId)
    // 随之重跑；若无条件重置，编辑器里改好的草稿（还没落库，因为用户并未离开本页）
    // 会被清成库里的旧值 —— 表现为「返回后条目内容空了/没更新」。
    fun load(bookId: String, entryId: String) = viewModelScope.launch {
        // 同一条目已从库加载过 ⇒ 直接返回，保住未落库的草稿（见 loadedFor 注释）
        if (loadedFor == (bookId to entryId)) return@launch
        loadedFor = bookId to entryId
        _uiState.value = WorldBookEntryUiState(bookId = bookId, entryId = entryId)

        // 书或条目不存在：置 loaded=true、exists=false，供页面显示「条目不存在」空态。
        val missing: () -> Unit = {
            _uiState.update { it.copy(loaded = true, exists = false) }
        }

        val book = worldBookRepo.getById(bookId) ?: run { missing(); return@launch }
        val entry = book.entries.firstOrNull { it.entryId == entryId } ?: run { missing(); return@launch }
        _uiState.value = WorldBookEntryUiState(
            loaded = true,
            exists = true,
            bookId = bookId,
            entryId = entryId,
            title = entry.title,
            keysText = entry.keys.joinToString("\n"),
            keysecondaryText = entry.keysecondary.joinToString("\n"),
            content = entry.content,
            constant = entry.constant,
            selective = entry.selective,
            selectiveLogic = entry.selectiveLogic,
            caseSensitive = entry.caseSensitive,
            matchWholeWords = entry.matchWholeWords,
            positionCode = entry.position.code,
            depthText = entry.depth.toString(),
            role = entry.role,
            sortOrderText = entry.sortOrder.toString(),
            probabilityText = entry.probability.toString(),
            useProbability = entry.useProbability,
        )
    }

    fun onTitleChange(title: String) = _uiState.update { it.copy(title = title) }
    fun onKeysTextChange(text: String) = _uiState.update { it.copy(keysText = text) }
    fun onKeysecondaryTextChange(text: String) = _uiState.update { it.copy(keysecondaryText = text) }
    fun onContentChange(content: String) = _uiState.update { it.copy(content = content) }
    fun onConstantChange(value: Boolean) = _uiState.update { it.copy(constant = value) }
    fun onSelectiveChange(value: Boolean) = _uiState.update { it.copy(selective = value) }
    fun onSelectiveLogicChange(value: Int) = _uiState.update { it.copy(selectiveLogic = value) }
    fun onCaseSensitiveChange(value: Boolean) = _uiState.update { it.copy(caseSensitive = value) }
    fun onMatchWholeWordsChange(value: Boolean) = _uiState.update { it.copy(matchWholeWords = value) }
    fun onPositionChange(code: Int) = _uiState.update { it.copy(positionCode = code) }
    fun onDepthTextChange(text: String) = _uiState.update { it.copy(depthText = text) }
    fun onRoleChange(role: Int) = _uiState.update { it.copy(role = role) }
    fun onSortOrderTextChange(text: String) = _uiState.update { it.copy(sortOrderText = text) }
    fun onProbabilityTextChange(text: String) = _uiState.update { it.copy(probabilityText = text) }
    fun onUseProbabilityChange(value: Boolean) = _uiState.update { it.copy(useProbability = value) }

    // 返回即保存：非法数字草稿回落库中原值，概率钳制 0..100。
    suspend fun save() {
        val s = _uiState.value
        if (!s.loaded || !s.exists || s.bookId.isBlank()) return
        val full = worldBookRepo.getById(s.bookId) ?: return
        val index = full.entries.indexOfFirst { it.entryId == s.entryId }
        if (index < 0) return
        val old = full.entries[index]
        val updated = old.copy(
            title = s.title.trim(),
            keys = s.keysText.splitLines(),
            keysecondary = s.keysecondaryText.splitLines(),
            content = s.content,
            constant = s.constant,
            selective = s.selective,
            selectiveLogic = s.selectiveLogic,
            caseSensitive = s.caseSensitive,
            matchWholeWords = s.matchWholeWords,
            position = WorldInfoPosition.fromCode(s.positionCode),
            depth = s.depthText.toIntOrNull() ?: old.depth,
            role = s.role,
            sortOrder = s.sortOrderText.toIntOrNull() ?: old.sortOrder,
            probability = (s.probabilityText.toIntOrNull() ?: old.probability).coerceIn(0, 100),
            useProbability = s.useProbability,
        )
        worldBookRepo.upsert(
            full.copy(entries = full.entries.toMutableList().also { it[index] = updated })
        )
    }

    // 关键字草稿 → 列表：按行拆分、去空白、滤空行。
    private fun String.splitLines() = split('\n').map { it.trim() }.filter { it.isNotEmpty() }
}
