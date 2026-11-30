package com.mine.mio.core.domain.tool

// 揭示注册表：search_tools 命中的工具名按会话记入激活集，下一轮声明进 tools 供模型调用。
// 会话级 LRU（32 会话 × 每会话 32 名），进程内单例，全方法 synchronized。
class ToolRevealRegistry(
    private val maxSessions: Int = MAX_SESSIONS,
    private val maxNamesPerSession: Int = MAX_NAMES_PER_SESSION,
) {

    private val sessions = LinkedHashMap<String, LinkedHashSet<String>>(16, 0.75f, true)

    // 记入激活集（本轮命中 ⇒ 下一轮声明进 tools）
    @Synchronized
    fun reveal(sessionId: String, toolNames: Collection<String>) {
        if (sessionId.isBlank() || toolNames.isEmpty()) return
        val set = sessions.getOrPut(sessionId) { LinkedHashSet() }
        toolNames.forEach { if (it.isNotBlank()) set.add(it) }
        // 每会话名 LRU：超封顶掐最旧（LinkedHashSet 无 LRU——重建保序裁尾）
        if (set.size > maxNamesPerSession) {
            val keep = set.toList().takeLast(maxNamesPerSession)
            set.clear()
            set.addAll(keep)
        }
        // 会话 LRU：超封顶逐出最旧会话
        while (sessions.size > maxSessions) {
            sessions.remove(sessions.keys.first())
        }
    }

    // 激活集快照（只读且严格保留首次揭示顺序，供 tools 声明尾追保 KV 前缀稳定）
    @Synchronized
    fun revealed(sessionId: String): Set<String> =
        if (sessionId.isBlank()) emptySet() else sessions[sessionId]?.let(::LinkedHashSet) ?: emptySet()

    // 清空某会话（删除会话时随清）
    @Synchronized
    fun clear(sessionId: String) {
        sessions.remove(sessionId)
    }

    private companion object {
        const val MAX_SESSIONS = 32
        const val MAX_NAMES_PER_SESSION = 32
    }
}
