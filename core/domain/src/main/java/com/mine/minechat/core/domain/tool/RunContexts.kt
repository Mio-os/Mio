package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.RunContext

// 根归属从真实会话树解析，不读当前选中会话或模型提供的 root 字段。
suspend fun SessionRepository.runRoot(sessionId: String): String {
    var id = sessionId
    val seen = hashSetOf<String>()
    while (true) {
        check(seen.add(id)) { "会话父级出现循环" }
        val session = checkNotNull(getById(id)) { "会话已不存在" }
        id = session.parentSessionId ?: return id
    }
}

suspend fun SessionRepository.userRunContext(sessionId: String): RunContext = RunContext.user(runRoot(sessionId))

// 搜索、请求声明共同消费的准入口；执行仍由同一权限服务复核。
interface ToolOfferPolicy {
    suspend fun filterOffers(identity: TurnIdentity, tools: List<com.mine.minechat.core.model.ToolDefinition>):
        List<com.mine.minechat.core.model.ToolDefinition>
}

suspend fun SessionRepository.resolveRunContext(sessionId: String, context: RunContext): RunContext {
    if (context.authority == null) return context
    val root = runRoot(sessionId)
    return if (context.userInitiated) context.copy(authority = context.authority?.copy(ownerSessionId = root))
    else context.also { check(it.authority?.let { a -> a.ownerSessionId == root } != false) { "AUTHORITY_EXPIRED: 任务根归属已改变" } }
}
