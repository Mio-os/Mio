package com.mine.minechat.feature.memory

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.consolidation.MemoryConsolidationScheduler
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryConsolidationStatus
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryScopeType
import com.mine.minechat.core.model.MemoryWriteResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// 记忆页 VM：scope 参数化单 VM，全局/助手/会话三薄壳共用，bind 决定当前域。
// bind 切域 = flatMapLatest 重订；组织/新建/历史全走当前绑定域。
@OptIn(ExperimentalCoroutinesApi::class)
class ScopedMemoryViewModel(
    private val memoryRepo: MemoryRepository,
    private val sessionRepo: SessionRepository,
    private val scheduler: MemoryConsolidationScheduler,
) : ViewModel() {

    private val scope = MutableStateFlow<MemoryScope?>(null)

    // 当前绑定域的文件清单（UI 按 category 分两栏页签）
    val files: StateFlow<List<MemoryFile>> = scope
        .flatMapLatest { it?.let(memoryRepo::filesFlow) ?: flowOf(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 展示序的渲染源（内存镜像）；拖拽中忽略仓库回流，避免覆盖拖拽中的顺序（对齐 ProviderViewModel）
    private val _files = MutableStateFlow<List<MemoryFile>>(emptyList())
    private var dragging = false

    init {
        viewModelScope.launch {
            files.collect { if (!dragging) _files.value = it }
        }
    }

    val changes = scope.flatMapLatest { it?.let(memoryRepo::changesFlow) ?: flowOf(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val consolidationStatus: StateFlow<MemoryConsolidationStatus> = scope
        .flatMapLatest { it?.let(scheduler::statusFlow) ?: flowOf(MemoryConsolidationStatus()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MemoryConsolidationStatus())

    // 沉淀会话列表（2026-11-09 面板分家：历史弹窗列该域 MEMORY 子会话；会话/助手/全局三域各查各的）
    val memorySessions: StateFlow<List<ChatSession>> = scope
        .flatMapLatest { s ->
            when (s?.type) {
                null -> flowOf(emptyList())
                MemoryScopeType.SESSION -> sessionRepo.observeMemorySessions(s.id)
                MemoryScopeType.ASSISTANT -> sessionRepo.observeMemorySessionsOfAssistant(s.id)
                MemoryScopeType.GLOBAL -> sessionRepo.observeMemorySessions(null)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 两栏页签（0 = 用户画像 / 1 = 综合记忆）
    private val _tab = MutableStateFlow(0)
    val tab: StateFlow<Int> = _tab.asStateFlow()

    // 一次性提示（新建重名 / 写结果），UI 消费后清空
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    // 薄壳唯一接线：绑定域（同值去重，换域重订）
    fun bind(scope: MemoryScope) {
        if (this.scope.value == scope) return
        this.scope.value = scope
    }

    fun onTabSelect(index: Int) {
        _tab.value = index
    }

    // 手动沉淀（当前域）
    fun organize() {
        val s = scope.value ?: return
        viewModelScope.launch { scheduler.organize(s) }
    }

    // 新建空文件：当前页签决定栏（tab0 = 用户画像，tab1 = 综合记忆）
    fun createFile(name: String) {
        val s = scope.value ?: return
        val clean = name.trim().replace(Regex("""[\\/:*?"<>|]"""), "")
        if (clean.isEmpty()) {
            _message.value = "文件名不能为空"
            return
        }
        val category = if (_tab.value == 0) MemoryCategory.PROFILE else MemoryCategory.COMPREHENSIVE
        viewModelScope.launch {
            when (memoryRepo.getFile(s, category, clean)) {
                null -> {
                    val content = "---\nname: $clean\ndescription: \naliases: []\n---\n"
                    when (memoryRepo.writeFile(s, category, clean, content, "new")) {
                        is MemoryWriteResult.Success -> Unit
                        is MemoryWriteResult.Conflict -> _message.value = "已存在同名文件：$clean"
                        is MemoryWriteResult.Rejected -> _message.value = "写入被拒绝：$clean"
                    }
                }
                else -> _message.value = "已存在同名文件：$clean"
            }
        }
    }

    fun consumeMessage() {
        _message.value = null
    }

    // 删除记忆文件（列表行三点 → 确认弹窗后到这）：免版本校验直删（UI 语义，对齐编辑页分字段直写）
    fun deleteFile(file: MemoryFile) {
        val s = scope.value ?: return
        viewModelScope.launch {
            val result = memoryRepo.deleteFile(s, file.category, file.name, null)
            when (result) {
                is MemoryWriteResult.Success -> _message.value = "已删除「${file.name}」"
                is MemoryWriteResult.Conflict -> _message.value = "文件已不存在，可能刚被删除：${file.name}"
                is MemoryWriteResult.Rejected -> _message.value = result.reason
            }
        }
    }

    // ---- 注入池：sort_order = 全列列表序（常驻与否都参与）；常驻开关已移入编辑页（2026-11-10），本 VM 不再碰 pinned ----

    // 拖拽中的内存序（null = 跟随仓库流）：拖拽全程只改这里，结束才一次性写库
    private val dragOrder = MutableStateFlow<Pair<MemoryCategory, List<String>>?>(null)

    // 两栏各自的展示列表（UI 唯一消费面）：全列按 sortOrder（同值 name 兜底稳定）——
    // 常驻开关只管进不进注入池，不管前后；拖拽期间叠加 dragOrder 的内存序。
    // 数据按页签可寻址，页签切换动效的两个副本各拿各的。
    val shownByCategory: StateFlow<Map<MemoryCategory, List<MemoryFile>>> =
        combine(_files, dragOrder) { all, dragState ->
            MemoryCategory.entries.associateWith { category ->
                val base = all.filter { it.category == category }.sortedWith(
                    compareBy({ it.sortOrder }, { it.name }),
                )
                val (dragCategory, names) = dragState ?: return@associateWith base
                if (dragCategory != category) return@associateWith base
                val byName = base.associateBy { it.name }
                names.mapNotNull { byName[it] }
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    // 当前页签的展示列表（动作面的便捷视图）
    val shownFiles: StateFlow<List<MemoryFile>> = combine(shownByCategory, _tab) { byCategory, tab ->
        byCategory[categoryOfTab(tab)].orEmpty()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 拖拽过程换位（仅内存，不落库）；from/to = 当前展示列表下标。
    // 顺序源 = dragOrder 自身（同步累积）：换位永远作用在上一次换位的结果上，
    // 不回读 shownFiles 等派生流——派生流滞后一帧会导致换错位再弹回（页面闪烁回跳的根因）。
    fun onMove(from: Int, to: Int) {
        val category = categoryOfTab(_tab.value)
        val current = dragOrder.value?.takeIf { it.first == category }?.second
            ?: shownByCategory.value[category].orEmpty().map { it.name }
        if (from !in current.indices || to !in current.indices || from == to) return
        dragging = true
        val next = current.toMutableList().apply { add(to, removeAt(from)) }
        dragOrder.value = category to next
    }

    // 拖拽结束：先把终序同步写进 _files 镜像（对齐 ProviderViewModel 的「拖拽序即渲染源」语义——
    // 拆覆盖层前底序已是终态，松手零回跳），再拆覆盖层；随后一次性全量写回库，
    // Room 回流到达时顺序与镜像一致，亦无视觉变化。
    fun onDragFinished() {
        if (!dragging) return
        dragging = false
        val (category, names) = dragOrder.value ?: return
        val orderIndex = names.withIndex().associate { (index, name) -> name to index }
        _files.value = _files.value.map { file ->
            if (file.category != category) file else orderIndex[file.name]?.let { file.copy(sortOrder = it) } ?: file
        }
        dragOrder.value = null
        val s = scope.value ?: return
        viewModelScope.launch { memoryRepo.reorder(s, category, names) }
    }

    private fun categoryOfTab(tab: Int): MemoryCategory = memoryCategoryOfTab(tab)
}

// 页签字号 → 记忆栏的唯一映射（0 = 用户画像 / 1 = 综合记忆）
internal fun memoryCategoryOfTab(tab: Int): MemoryCategory =
    if (tab == 0) MemoryCategory.PROFILE else MemoryCategory.COMPREHENSIVE
