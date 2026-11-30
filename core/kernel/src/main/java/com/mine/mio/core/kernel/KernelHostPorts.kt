package com.mine.mio.core.kernel

import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatSession

// 宿主向 AgentKernel 一次性挂载的不可变能力集：消灭装配期逐个打补丁的 5 处可变 var 端口。
data class KernelHostConfig(
    val createSession: (suspend (String) -> String?)? = null,
    val deleteSession: (suspend (String) -> Unit)? = null,
    val listAssistants: (suspend () -> List<Assistant>)? = null,
    val listSessions: (suspend (String?) -> List<ChatSession>)? = null,
    val getTimeline: (suspend (String) -> List<ChatMessage>)? = null,
) {
    companion object {
        val EMPTY = KernelHostConfig()
    }
}

// AgentKernel 的宿主接线口（自本类拆出守 300 硬门）：会话生命周期 / 数据查询。
// 通过 attachHost 原子替换不可变配置快照；转发函数空值安全（空表/直通）。
internal class KernelHostPorts(
    // 会话删除前的取消+清场回调（deleteSession 组合动作的内核半段）。
    private val cancelAndForget: (String) -> Unit,
) {
    @Volatile
    private var config: KernelHostConfig = KernelHostConfig.EMPTY

    fun attach(config: KernelHostConfig) {
        this.config = config
    }

    suspend fun createSession(assistantId: String): String? = config.createSession?.invoke(assistantId)

    // 删除组合动作：取消在飞 → 内核清场 → 宿主删行（顺序即契约）。
    suspend fun deleteSession(sessionId: String) {
        config.deleteSession?.invoke(sessionId) ?: cancelAndForget(sessionId)
    }

    suspend fun listAssistants(): List<Assistant> = config.listAssistants?.invoke() ?: emptyList()
    suspend fun listSessions(assistantId: String? = null): List<ChatSession> = config.listSessions?.invoke(assistantId) ?: emptyList()
    suspend fun getTimeline(sessionId: String): List<ChatMessage> = config.getTimeline?.invoke(sessionId) ?: emptyList()
}
