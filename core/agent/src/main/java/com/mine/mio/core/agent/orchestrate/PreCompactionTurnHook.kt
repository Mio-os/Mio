package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.domain.lifecycle.HookExecutionMode
import com.mine.mio.core.domain.lifecycle.TurnCommittedContext
import com.mine.mio.core.domain.lifecycle.TurnLifecycleHook
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.SessionType

// 后台预压缩钩子（BACKGROUND 托管执行）：
// 在主会话每轮回复落库提交后检测水位；达到预压缩比例（默认 50%）时在后台静默压缩前 (100-keep)%
// 并直接落库摘要行作为新锚点，零阻塞前台、立即刷新上下文环。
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
