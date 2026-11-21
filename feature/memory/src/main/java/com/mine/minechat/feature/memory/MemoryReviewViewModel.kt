package com.mine.minechat.feature.memory

import com.mine.minechat.core.domain.chat.ChainWindow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.consolidation.MemoryConsolidationScheduler
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal data class ReviewSelection(val session: ChatSession, val first: String, val last: String, val label: String)

internal class MemoryReviewViewModel(
    private val messages: MessageRepository,
    private val files: com.mine.minechat.core.domain.repository.MemoryRepository,
    private val sessions: SessionRepository,
    private val scheduler: MemoryConsolidationScheduler,
) : ViewModel() {
    val results = MutableStateFlow<Map<ReviewSelection, String>>(emptyMap())
    val running = MutableStateFlow(false)

    suspend fun choices(scope: MemoryScope): List<ChatSession> = when (scope.type) {
        MemoryScopeType.SESSION -> listOfNotNull(sessions.getById(scope.id))
        MemoryScopeType.ASSISTANT -> sessions.observeByAssistant(scope.id).first()
        MemoryScopeType.GLOBAL -> sessions.observeMainSessions().first()
    }.filter { it.sessionType == SessionType.MAIN }

    suspend fun timeline(session: ChatSession) =
        ChainWindow.completedUserTurns(messages.getTimeline(session.id).messages)

    suspend fun evidence(change: MemoryChange): String {
        if (change.sourceMessage.isEmpty()) {
            val ref = change.sourceFile
            val (type, owner, category, name) = ref.substringBeforeLast('@').split('/', limit = 4)
            val file = files.getFile(MemoryScope(MemoryScopeType.valueOf(type), owner), MemoryCategory.valueOf(category), name)
            return when {
                file == null -> ref + "\n来源文件已删除"
                file.version != ref.substringAfterLast('@') -> ref + "\n来源文件已有更新版本"
                else -> ref + "\n" + file.content
            }
        }
        val message = messages.messageVersion(change.sourceMessage)
            ?: return "来源消息已删除"
        val title = sessions.getById(change.sourceSession)?.title.orEmpty()
        return listOf(title, message.memoryReviewText()).filter(String::isNotBlank).joinToString("\n")
    }

    fun run(selected: List<ReviewSelection>) {
        if (!running.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                for (range in selected) {
                    val result = scheduler.review(range.session.id, range.first, range.last)
                    val text = result.error ?: result.skippedReason ?: "完成，更新 " +
                        (result.changedFiles.size + result.deletedFiles.size) + " 个文件"
                    results.value = results.value + (range to text)
                }
            } finally {
                running.value = false
            }
        }
    }
}

internal fun ChatMessage.memoryReviewText(): String =
    parts.filterIsInstance<ChatMessagePart.Text>().joinToString("\n") { it.content }.ifBlank { "（非文字消息）" }
