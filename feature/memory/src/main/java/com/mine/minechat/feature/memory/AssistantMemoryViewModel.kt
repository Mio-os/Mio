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
 * 助手记忆页 VM（三级同构「记忆」）：路由 assistantId 钉死——
 * 文件清单 = 该助手域 filesFlow（UI 按 category 列分两栏页签：tab0 用户画像 = PROFILE，tab1 综合记忆 = 其余）；
 * 「沉淀」顶栏钮 = organize(assistant)（该助手会话逐个跑会话路）；历史 = ASSISTANT 键聚合行。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AssistantMemoryViewModel(
    private val memoryRepo: MemoryRepository,
    private val scheduler: MemoryConsolidationScheduler,
) : ViewModel() {

    private val assistantId = MutableStateFlow("")


    val files: StateFlow<List<MemoryFile>> = assistantId
        .flatMapLatest { id ->
            if (id.isBlank()) flowOf(emptyList()) else memoryRepo.filesFlow(MemoryScope.assistant(id))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val consolidationStatus: StateFlow<MemoryConsolidationStatus> = assistantId
        .flatMapLatest { id ->
            if (id.isBlank()) flowOf(MemoryConsolidationStatus()) else scheduler.statusFlow(MemoryScope.assistant(id))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MemoryConsolidationStatus())

    private val _tab = MutableStateFlow(0)
    val tab: StateFlow<Int> = _tab.asStateFlow()

    /** 沉淀历史（ASSISTANT 键聚合行，历史弹窗消费）。 */
    val runs: StateFlow<List<MemoryConsolidationRun>> = assistantId
        .flatMapLatest { id ->
            if (id.isBlank()) flowOf(emptyList()) else memoryRepo.runsFlow(MemoryScope.assistant(id))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 一次性提示（新建重名），UI 消费后清空。 */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    fun load(id: String) {
        if (assistantId.value == id) return
        assistantId.value = id
    }

    fun onTabSelect(index: Int) {
        _tab.value = index
    }

    /** 沉淀角色记忆：该助手的会话逐个跑会话路（卡+角色库双产物）。 */
    fun organize() {
        val id = assistantId.value
        if (id.isBlank()) return
        viewModelScope.launch { scheduler.organize(MemoryScope.assistant(id)) }
    }

    /** 清空沉淀历史（只清历史行，不动记忆本体）。 */
    fun clearHistory() {
        val id = assistantId.value
        if (id.isBlank()) return
        viewModelScope.launch { memoryRepo.clearRuns(MemoryScope.assistant(id)) }
    }

    /** 新建空文件：当前页签决定栏（tab0 = 用户画像，tab1 = 综合记忆）。 */
    fun createFile(name: String) {
        val id = assistantId.value
        if (id.isBlank()) return
        val clean = name.trim().replace(Regex("""[\\/:*?"<>|]"""), "")
        if (clean.isEmpty()) {
            _message.value = "文件名不能为空"
            return
        }
        val category = if (_tab.value == 0) MemoryCategory.PROFILE else MemoryCategory.COMPREHENSIVE
        val scope = MemoryScope.assistant(id)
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
