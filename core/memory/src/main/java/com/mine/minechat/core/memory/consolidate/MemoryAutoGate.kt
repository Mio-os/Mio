package com.mine.minechat.core.memory.consolidate

import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ConfigRepository
import com.mine.minechat.core.domain.repository.SessionRepository

// 自动记忆三级闸门（调度器消费）：会话快照 → 助手配置行 → 全局行 → 默认开；
// 与工具组无关——沉淀是框架派发的后台子代理，不吃主聊天的工具声明面。
internal class MemoryAutoGate(
    private val assistantRepo: AssistantRepository,
    private val configRepo: ConfigRepository,
    private val sessionRepo: SessionRepository,
) {
    // 会话路的生效开关（会话/助手都查不到 = 走全局默认）
    suspend fun enabledFor(sessionId: String): Boolean {
        val session = sessionRepo.getById(sessionId) ?: return false
        val assistant = assistantRepo.getById(session.assistantId) ?: return false
        return session.config?.memoryAuto
            ?: assistantRepo.assistantConfig(assistant.id).memoryAuto
            ?: configRepo.global().memoryAuto
            ?: true
    }

    // 全局路的生效开关
    suspend fun globalEnabled(): Boolean = configRepo.global().memoryAuto ?: true
}
