package com.mine.minechat.feature.memory

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.ChatSelection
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
 * 会话记忆页 VM（#55，三级同构「记忆」的会话级薄壳——**自 feature:chat 的 sheet 版整体迁移**，逻辑零改）：
 * 看的就是**当前会话**桶——两栏 = 用户画像（/profile/）/ 综合记忆（其余，含 /notes/），跟全局/助手级同构；
 * 沉淀 = organize(session)（会话路：会话桶 + 角色桶双落笔）；历史 = SESSION:sid 键持久行。
 * sessionId 跟 ChatSelection 走（页面在当前会话语境里打开）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionMemoryViewModel(
    private val memoryRepo: MemoryRepository,
    private val scheduler: MemoryConsolidationScheduler,
    private val selection: ChatSelection,
) : ViewModel() {

    val sessionId: StateFlow<String?> = selection.selectedSessionId

    val files: StateFlow<List<MemoryFile>> = sessionId
        .flatMapLatest { sid ->
            if (sid.isNullOrBlank()) flowOf(emptyList()) else memoryRepo.filesFlow(MemoryScope.session(sid))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val consolidationStatus: StateFlow<MemoryConsolidationStatus> = sessionId
        .flatMapLatest { sid ->
            if (sid.isNullOrBlank()) flowOf(MemoryConsolidationStatus())
            else scheduler.statusFlow(MemoryScope.session(sid))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MemoryConsolidationStatus())

    val runs: StateFlow<List<MemoryConsolidationRun>> = sessionId
        .flatMapLatest { sid ->
            if (sid.isNullOrBlank()) flowOf(emptyList()) else memoryRepo.runsFlow(MemoryScope.session(sid))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 两栏页签（0 = 用户画像 / 1 = 综合记忆），三级同构。 */
    private val _tab = MutableStateFlow(0)
    val tab: StateFlow<Int> = _tab.asStateFlow()

    fun onTabSelect(index: Int) {
        _tab.value = index
    }

    /** 一次性提示（新建重名），UI 消费后清空。 */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** 立即沉淀本会话（会话路手动档：会话桶 + 角色桶双落笔；文件流自动跟随）。 */
    fun organize() {
        val sid = sessionId.value ?: return
        viewModelScope.launch { scheduler.organize(MemoryScope.session(sid)) }
    }

    /** 清空本会话沉淀历史（只清历史行，不动记忆本体）。 */
    fun clearHistory() {
        val sid = sessionId.value ?: return
        viewModelScope.launch { memoryRepo.clearRuns(MemoryScope.session(sid)) }
    }

    /** 新建空文件：当前页签决定栏（tab0 = 用户画像，tab1 = 综合记忆），随本会话存亡。 */
    fun createFile(name: String) {
        val sid = sessionId.value ?: return
        val clean = name.trim().replace(Regex("""[\\/:*?"<>|]"""), "")
        if (clean.isEmpty()) {
            _message.value = "文件名不能为空"
            return
        }
        val category = if (_tab.value == 0) MemoryCategory.PROFILE else MemoryCategory.COMPREHENSIVE
        val scope = MemoryScope.session(sid)
        viewModelScope.launch {
            when (memoryRepo.getFile(scope, category, clean)) {
                null -> {
                    val content = "---\nname: $clean\ndescription: \naliases: []\n---\n"
                    when (memoryRepo.writeFile(scope, category, clean, content, "new")) {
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
