package com.mine.minechat.feature.chat.composer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.consolidation.MemoryConsolidationScheduler
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.model.MemoryConsolidationRun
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
 * 会话记忆 sheet VM（M3 后演进·用户拍板，三级同构第三级）：看的就是**当前会话**的记忆——
 * 现场卡（最新版）+ SESSION 域文件（[M3 前只存卡，现放行文件库，随本会话存亡]）；
 * 沉淀 = organize(session)（会话路：卡 + 角色库双产物）；历史 = SESSION:sid 键持久行。
 * sessionId 跟 ChatSelection 走（sheet 在当前会话语境里打开）。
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

    private val _sceneCard = MutableStateFlow<MemorySceneCard?>(null)
    val sceneCard: StateFlow<MemorySceneCard?> = _sceneCard.asStateFlow()

    /** 一次性提示（新建重名），UI 消费后清空。 */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** sheet 每次打开 / 换会话时刷卡（最新版快照，不走祖先集——展示口径）。 */
    fun refreshCard() {
        val sid = sessionId.value ?: return
        viewModelScope.launch {
            _sceneCard.value = runCatching { memoryRepo.readLatestSceneCard(sid) }.getOrNull()
        }
    }

    /** 立即沉淀本会话（会话路手动档：现场卡 + 角色库双产物）。 */
    fun organize() {
        val sid = sessionId.value ?: return
        viewModelScope.launch {
            scheduler.organize(MemoryScope.session(sid))
            refreshCard() // 沉淀完刷卡（run 走异步，此处仅顺带刷新展示）
        }
    }

    /** 清空本会话沉淀历史（只清历史行，不动记忆本体）。 */
    fun clearHistory() {
        val sid = sessionId.value ?: return
        viewModelScope.launch { memoryRepo.clearRuns(MemoryScope.session(sid)) }
    }

    /** 新建空文件（落 /notes/ 前缀，SESSION 域随本会话存亡）。 */
    fun createFile(name: String) {
        val sid = sessionId.value ?: return
        val clean = name.trim().replace(Regex("""[\\/:*?"<>|]"""), "")
        if (clean.isEmpty()) {
            _message.value = "文件名不能为空"
            return
        }
        val path = "/notes/$clean.md"
        val scope = MemoryScope.session(sid)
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
