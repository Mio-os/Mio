package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.domain.lifecycle.HookExecutionMode
import com.mine.mio.core.domain.lifecycle.TurnCommittedContext
import com.mine.mio.core.domain.lifecycle.TurnLifecycleHook
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.SessionType

// 后台预压缩钩子（P2-2A，BACKGROUND 托管执行）：
// 在主会话每轮回复落库提交后、用户阅读/思考的空闲窗口检测水位；
// 处于 [triggerPercent - 12%, triggerPercent] 预热区时后台异步算好候选摘要写入 PreCompactionCache，
// 不改写 Room 消息树、不动当前 KV 缓存，真撞线时零等待秒切。
class PreCompactionTurnHook(
    private val sessions: SessionRepository,
    private val assistants: AssistantRepository,
    private val messages: MessageRepository,
    private val preCompactor: suspend (com.mine.mio.core.model.Assistant, String, List<com.mine.mio.core.model.ChatMessage>) -> Boolean,
) : TurnLifecycleHook {

    override val id: String = HOOK_ID
    override val priority: Int = DEFAULT_PRIORITY
    override val committedExecutionMode: HookExecutionMode = HookExecutionMode.BACKGROUND

    override suspend fun onTurnCommittedAsync(context: TurnCommittedContext) {
        val sessionId = context.sessionId
        if (sessionId.isBlank()) return
        val session = sessions.getById(sessionId) ?: return
        if (session.sessionType != SessionType.MAIN) return
        val assistant = assistants.getById(session.assistantId) ?: return
        val chain = messages.getTimeline(sessionId).messages
        if (chain.isEmpty()) return
        preCompactor(assistant, sessionId, chain)
    }

    companion object {
        const val HOOK_ID = "builtin.pre_compaction"
        const val DEFAULT_PRIORITY = 850
    }
}
