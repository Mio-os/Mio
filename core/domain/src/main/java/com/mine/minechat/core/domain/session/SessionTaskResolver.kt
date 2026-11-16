package com.mine.minechat.core.domain.session

import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatSession

// 会话任务解析口（服务化方案 T9.1，design/功能/Agent内核/服务化方案.md）：sessionId → 会话 + 助手——
// 内核自持一轮的第一步。助手解析：显式 assistantId 优先（UI 主路径/重生成随请求携带）；
// 缺省回退会话归属（程序化/子代理）。
// 成功结果提供本会话的生效配置，历史由执行入口读取。
interface SessionTaskResolver {
    // 会话或助手任一缺失 = Failed（带原因）；消费方自行决定静默返回或可读报错，保持各自文案零漂移。
    suspend fun resolve(sessionId: String, assistantId: String? = null): SessionResolution
}

// 解析产物：会话 + 助手（成功）或失败原因。
sealed class SessionResolution {
    data class Resolved(val session: ChatSession, val assistant: Assistant) : SessionResolution() {
        val config get() = AgentConfigResolver.forSession(session, assistant)
    }

    enum class Reason { SESSION_MISSING, ASSISTANT_MISSING }
    data class Failed(val reason: Reason) : SessionResolution()
}
