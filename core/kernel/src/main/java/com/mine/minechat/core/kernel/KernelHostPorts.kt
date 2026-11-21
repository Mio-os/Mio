package com.mine.minechat.core.kernel

import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatSession

// AgentKernel 的宿主接线口（自本类拆出守 300 硬门）：会话生命周期 / 数据查询。
// 全部「宿主装配期注入；null = 不可用」；转发函数空值安全（空表/直通）。
internal class KernelHostPorts(
    // 会话删除前的取消+清场回调（deleteSession 组合动作的内核半段）。
    private val cancelAndForget: (String) -> Unit,
) {

    // ---- 会话生命周期 ----
    var createSessionFn: (suspend (String) -> String?)? = null
    var deleteSessionFn: (suspend (String) -> Unit)? = null

    // ---- 数据查询 ----
    var listAssistantsFn: (suspend () -> List<Assistant>)? = null
    var listSessionsFn: (suspend (String?) -> List<ChatSession>)? = null
    var getTimelineFn: (suspend (String) -> List<ChatMessage>)? = null

    suspend fun createSession(assistantId: String): String? = createSessionFn?.invoke(assistantId)

    // 删除组合动作：取消在飞 → 内核清场 → 宿主删行（顺序即契约）。
    suspend fun deleteSession(sessionId: String) {
        deleteSessionFn?.invoke(sessionId) ?: cancelAndForget(sessionId)
    }

    suspend fun listAssistants(): List<Assistant> = listAssistantsFn?.invoke() ?: emptyList()
    suspend fun listSessions(assistantId: String? = null): List<ChatSession> = listSessionsFn?.invoke(assistantId) ?: emptyList()
    suspend fun getTimeline(sessionId: String): List<ChatMessage> = getTimelineFn?.invoke(sessionId) ?: emptyList()
}
