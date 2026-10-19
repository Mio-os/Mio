package com.mine.minechat.feature.memory

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.consolidation.MemoryConsolidationScheduler
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.MemoryConsolidationStatus
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemorySceneCard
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
 * 助手记忆页 VM（M3方案 §1 M3-4 两页签版）：路由 assistantId 钉死——
 * 文件清单 = 该助手域 filesFlow（UI 按 path 前缀分页签：tab0 角色画像 = /user-view/，tab1 综合记忆 = 其余）；
 * 「沉淀」顶栏钮 = organize(assistant)（该助手会话逐个跑会话路）；
 * 现场卡 = 当前选中会话**属于该助手**时的一次性预览（不属则空态，不串台）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AssistantMemoryViewModel(
    private val memoryRepo: MemoryRepository,
    private val messageRepo: MessageRepository,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
    private val scheduler: MemoryConsolidationScheduler,
    private val selection: ChatSelection,
) : ViewModel() {

    private val assistantId = MutableStateFlow("")

    /** 助手名（页面标题用；空 = 未加载/已删除兜底「记忆」）。 */
    private val _name = MutableStateFlow("")
    val name: StateFlow<String> = _name.asStateFlow()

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

    /** 一次性提示（新建重名），UI 消费后清空。 */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _sceneCard = MutableStateFlow<MemorySceneCard?>(null)
    val sceneCard: StateFlow<MemorySceneCard?> = _sceneCard.asStateFlow()

    fun load(id: String) {
        if (assistantId.value == id) return
        assistantId.value = id
        viewModelScope.launch {
            _name.value = runCatching { assistantRepo.getById(id)?.name.orEmpty() }.getOrDefault("")
            val sid = selection.selectedSessionId.value ?: return@launch
            val session = runCatching { sessionRepo.getById(sid) }.getOrNull() ?: return@launch
            if (session.assistantId != id) return@launch // 当前会话不属于这个助手：现场卡空态
            val card = runCatching { messageRepo.getTimeline(sid).messages }.getOrNull()
                ?.let { messages -> runCatching { memoryRepo.readSceneCard(sid, messages.map { it.id }.toSet()) }.getOrNull() }
            _sceneCard.value = card
        }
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

    /** 新建空文件：当前页签决定前缀（角色画像 = /user-view/，综合记忆 = /characters/）。 */
    fun createFile(name: String) {
        val id = assistantId.value
        if (id.isBlank()) return
        val clean = name.trim().replace(Regex("""[\\/:*?"<>|]"""), "")
        if (clean.isEmpty()) {
            _message.value = "文件名不能为空"
            return
        }
        val path = "${if (_tab.value == 0) "/user-view/" else "/characters/"}$clean.md"
        val scope = MemoryScope.assistant(id)
        viewModelScope.launch {
            when (val existing = memoryRepo.getFile(scope, path)) {
                null -> {
                    val content = "---\ntitle: $clean\ndescription: \naliases: []\n---\n"
                    when (memoryRepo.writeFile(scope, path, content, "new")) {
                        is MemoryWriteResult.Success -> Unit
                        is MemoryWriteResult.Conflict -> _message.value = "文件已存在：$path"
                        is MemoryWriteResult.Rejected -> _message.value = "写入被拒绝：$path"
                    }
                }
                else -> _message.value = "文件已存在：$path"
            }
        }
    }

    fun consumeMessage() {
        _message.value = null
    }
}
