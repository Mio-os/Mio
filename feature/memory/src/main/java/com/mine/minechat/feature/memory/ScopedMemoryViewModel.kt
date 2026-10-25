package com.mine.minechat.feature.memory

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.consolidation.MemoryConsolidationScheduler
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryConsolidationStatus
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemoryScope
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

/**
 * 记忆页 VM（#55 遗留收口：三 VM 收敛为 **scope 参数化单 VM**——全局/助手/会话三薄壳共用，
 * 唯一差异 [bind] 的 scope 从哪来：全局 = `global()` 恒定、助手 = 路由 assistantId、会话 = 当前会话）。
 * 未 bind = 三流空默认且一切动作不进仓库；bind 切域 = flatMapLatest 重订新域。
 * 组织/新建/清史/历史全走当前绑定域——注入语义（每次请求临时组装）在记忆侧同构：
 * 记忆是原料库，每次生成按当时 config 临时取用，历史消息不携带快照。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScopedMemoryViewModel(
    private val memoryRepo: MemoryRepository,
    private val scheduler: MemoryConsolidationScheduler,
) : ViewModel() {

    private val scope = MutableStateFlow<MemoryScope?>(null)

    /** 当前绑定域的文件清单（UI 按 category 列分两栏页签）。 */
    val files: StateFlow<List<MemoryFile>> = scope
        .flatMapLatest { it?.let(memoryRepo::filesFlow) ?: flowOf(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val consolidationStatus: StateFlow<MemoryConsolidationStatus> = scope
        .flatMapLatest { it?.let(scheduler::statusFlow) ?: flowOf(MemoryConsolidationStatus()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MemoryConsolidationStatus())

    /** 沉淀历史（当前域的持久 run 列表，历史弹窗消费）。 */
    val runs: StateFlow<List<MemoryConsolidationRun>> = scope
        .flatMapLatest { it?.let(memoryRepo::runsFlow) ?: flowOf(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 两栏页签（0 = 用户画像 / 1 = 综合记忆），三级同构。 */
    private val _tab = MutableStateFlow(0)
    val tab: StateFlow<Int> = _tab.asStateFlow()

    /** 一次性提示（新建重名 / 写结果），UI 消费后清空。 */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** 薄壳唯一接线：绑定域（同值去重，换域 = flatMapLatest 重订）。 */
    fun bind(scope: MemoryScope) {
        if (this.scope.value == scope) return
        this.scope.value = scope
    }

    fun onTabSelect(index: Int) {
        _tab.value = index
    }

    /** 手动沉淀（当前域；全局路 = 全库整理，助手路 = 该助手会话批，会话路 = 本会话双落笔）。 */
    fun organize() {
        val s = scope.value ?: return
        viewModelScope.launch { scheduler.organize(s) }
    }

    /** 清空沉淀历史（只清历史行，不动记忆本体）。 */
    fun clearHistory() {
        val s = scope.value ?: return
        viewModelScope.launch { memoryRepo.clearRuns(s) }
    }

    /** 新建空文件：当前页签决定栏（tab0 = 用户画像，tab1 = 综合记忆）。 */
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

    // ---- 注入池（常驻开关 + 拖拽排序）----
    // 排序与开关只影响 `{{memory_*}}`/`{{profile_*}}` 六宏拼池，不碰 content、不动 updatedAt、不动版本号。

    /**
     * 拖拽中的内存序（key = 页签栏，null = 跟随仓库流）：拖拽全程只改这里，
     * 结束才一次性写库——避免异步落库与跟手动画竞态导致瞬移（同 ProviderViewModel 先例）。
     */
    private val dragOrder = MutableStateFlow<Pair<MemoryCategory, List<String>>?>(null)

    /**
     * **两栏各自的展示列表**（UI 唯一消费面）：按栏过滤 + 池内顺序（常驻在前按 sortOrder，
     * 非常驻在后按 name）——**展示序 = 注入序**，用户拖出来的顺序就是他看到的顺序；
     * 拖拽期间叠加 [dragOrder] 的内存序（跟手）。
     *
     * **为什么按栏各备一份、而不是只给「当前页签」那份投影（2026-10-25 修）**：
     * 页签切换动效 = `AnimatedContent` 同时跑两份内容（离场副本 + 进场副本），骨架契约是
     * 「内容按自己拿到的 [animatedTab] 渲染」（`SettingsTabsPage` 的 `content` 入参就是该副本
     * 的页签字号）。旧实现只暴露恒等于 `_tab` 的单投影，离场副本因此在点击瞬间被喂成新页签
     * 的数据——气泡原地蒸发/原地冒出，再滑一段空动画（用户逐帧取证）。**数据必须按页签可寻址**，
     * 动画的两个副本才各自拿到自己的那一份。
     */
    val shownByCategory: StateFlow<Map<MemoryCategory, List<MemoryFile>>> =
        combine(files, dragOrder) { all, dragging ->
            MemoryCategory.entries.associateWith { category ->
                val base = all.filter { it.category == category }.sortedWith(
                    compareBy({ !it.pinned }, { if (it.pinned) it.sortOrder else 0 }, { it.name }),
                )
                val (dragCategory, names) = dragging ?: return@associateWith base
                if (dragCategory != category) return@associateWith base
                val byName = base.associateBy { it.name }
                names.mapNotNull { byName[it] }
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** 当前页签的展示列表（= [shownByCategory] 按 [_tab] 取值；新建定栏/拖拽换位等动作面的便捷视图）。 */
    val shownFiles: StateFlow<List<MemoryFile>> = combine(shownByCategory, _tab) { byCategory, tab ->
        byCategory[categoryOfTab(tab)].orEmpty()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 常驻开关：立即写库（单列 UPDATE，不动 content / updatedAt / 版本号）。 */
    fun setPinned(file: MemoryFile, pinned: Boolean) {
        val s = scope.value ?: return
        // 新开的常驻项排到池尾：取当前栏常驻项的最大 sortOrder + 1（并列也可，按 name 兜底稳定）
        val nextOrder = files.value
            .filter { it.category == file.category && it.pinned && it.name != file.name }
            .maxOfOrNull { it.sortOrder + 1 } ?: 0
        viewModelScope.launch { memoryRepo.setPinned(s, file.category, file.name, pinned, nextOrder) }
    }

    /** 拖拽过程换位（仅内存，不落库）；[from]/[to] = 当前展示列表下标。 */
    fun onMove(from: Int, to: Int) {
        val shown = shownFiles.value
        if (from !in shown.indices || to !in shown.indices || from == to) return
        val next = shown.toMutableList().apply { add(to, removeAt(from)) }
        dragOrder.value = categoryOfTab(_tab.value) to next.map { it.name }
    }

    /** 拖拽结束：按最终 UI 顺序把**常驻项**全量重写 sortOrder（无拖动零写）。 */
    fun onDragFinished() {
        val s = scope.value ?: return
        val (category, names) = dragOrder.value ?: return
        dragOrder.value = null
        val ordered = names.filter { name -> files.value.any { it.name == name && it.pinned } }
        if (ordered.isEmpty()) return
        viewModelScope.launch { memoryRepo.reorderPinned(s, category, ordered) }
    }

    private fun categoryOfTab(tab: Int): MemoryCategory = memoryCategoryOfTab(tab)
}

/**
 * 页签字号 → 记忆栏的唯一映射（VM 定栏与页面按 [animatedTab] 取数共用一份，防两处漂移）。
 * 0 = 用户画像 / 1 = 综合记忆，三级同构。
 */
internal fun memoryCategoryOfTab(tab: Int): MemoryCategory =
    if (tab == 0) MemoryCategory.PROFILE else MemoryCategory.COMPREHENSIVE
