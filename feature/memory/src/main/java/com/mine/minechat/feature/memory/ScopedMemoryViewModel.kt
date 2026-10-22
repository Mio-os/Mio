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
}
