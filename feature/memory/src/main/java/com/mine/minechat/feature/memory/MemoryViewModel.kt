package com.mine.minechat.feature.memory

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.dream.MemoryDreamScheduler
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.model.MemoryDreamStatus
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemorySceneCard
import com.mine.minechat.core.model.MemoryScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 记忆总览页 VM（方案 §3.9）：三分区数据源 + 手动整理动作。
 * - 全局记忆文件 = GLOBAL 域 filesFlow（Room 热流，编辑保存/做梦产物自动刷）；
 * - 会话现场卡 = 当前选中会话按链祖先集取版（回退最新版）；
 * - 做梦状态 = GLOBAL 域 statusFlow（running / lastRun，失败可重试）。
 */
class MemoryViewModel(
    private val memoryRepo: MemoryRepository,
    private val messageRepo: MessageRepository,
    private val dreamScheduler: MemoryDreamScheduler,
    selection: ChatSelection,
) : ViewModel() {

    val files: StateFlow<List<MemoryFile>> = memoryRepo.filesFlow(MemoryScope.global())
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _sceneCard = MutableStateFlow<MemorySceneCard?>(null)
    val sceneCard: StateFlow<MemorySceneCard?> = _sceneCard.asStateFlow()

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
}
