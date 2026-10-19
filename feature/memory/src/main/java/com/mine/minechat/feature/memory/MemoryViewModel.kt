package com.mine.minechat.feature.memory

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.dream.MemoryDreamScheduler
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.model.MemoryDreamStatus
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemoryScope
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
 * 记忆总览页 VM（方案 §3.9 + M2方案 M2-4）：四路数据 + 手动整理动作。
 * - 当前助手记忆 = 选中助手域 filesFlow（切助手即切内容；无选中 = 空流）；
 * - 全局记忆 = GLOBAL 域 filesFlow（Room 热流）；
 * - 会话现场卡 = 当前选中会话按链祖先集取版（回退最新版）；
 * - 做梦状态 = GLOBAL 域 statusFlow（running / lastRun，失败可重试）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MemoryViewModel(
    private val memoryRepo: MemoryRepository,
    private val messageRepo: MessageRepository,
    private val dreamScheduler: MemoryDreamScheduler,
    private val selection: ChatSelection,
) : ViewModel() {

    /** 当前选中的助手 id（空串 = 无 → 助手分区空态）。 */
    private val assistantId = selection.currentAssistantId

    val assistantFiles: StateFlow<List<MemoryFile>> = assistantId
        .flatMapLatest { id ->
            if (id.isBlank()) flowOf(emptyList()) else memoryRepo.filesFlow(MemoryScope.assistant(id))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val files: StateFlow<List<MemoryFile>> = memoryRepo.filesFlow(MemoryScope.global())
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _sceneCard = MutableStateFlow<com.mine.minechat.core.model.MemorySceneCard?>(null)
    val sceneCard: StateFlow<com.mine.minechat.core.model.MemorySceneCard?> = _sceneCard.asStateFlow()

    private val sceneSessionId: String? = selection.selectedSessionId.value

    val dreamStatus: StateFlow<MemoryDreamStatus> = dreamScheduler.statusFlow(MemoryScope.global())
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MemoryDreamStatus())

    init {
        val sid = sceneSessionId
        if (sid != null) {
            viewModelScope.launch {
                // 祖先集取当前链全量 id（总览页无分叉语境，整链 = 任何锚都命中，回退最新版兜底）
                val ancestors = runCatching { messageRepo.getTimeline(sid).messages.map { it.id }.toSet() }
                    .getOrDefault(emptySet())
                val card = runCatching { memoryRepo.readSceneCard(sid, ancestors) }.getOrNull()
                    ?: runCatching { memoryRepo.readLatestSceneCard(sid) }.getOrNull()
                _sceneCard.value = card
            }
        }
    }

    /** 手动整理：sessionScope = true 整理当前会话现场卡；false = 全库（顺带清理一遍，方案 D5 手动档）。 */
    fun organize(sessionScope: Boolean) {
        val sid = sceneSessionId
        viewModelScope.launch {
            if (sessionScope && sid != null) {
                dreamScheduler.organize(MemoryScope.session(sid))
            } else {
                dreamScheduler.organize(MemoryScope.global())
            }
        }
    }

    /** 手动整理当前助手域（M2-4：助手分区动作行）。无选中助手时由 UI 收禁用/隐藏，不进这里。 */
    fun organizeAssistant() {
        val id = assistantId.value
        if (id.isBlank()) return
        viewModelScope.launch { dreamScheduler.organize(MemoryScope.assistant(id)) }
    }
}
