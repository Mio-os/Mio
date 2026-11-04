package com.mine.minechat.core.domain.tool

/**
 * **揭示注册表**（#67 激活制，D4 修订口）：`search_tools` 命中的工具名按**会话**记入激活集，
 * 下一轮请求组装（resolveTurn）把它们池内的 definition 并进 tools 数组 ⇒ 被正式声明、
 * 模型可调（function calling 的硬边界：可调用 ⇔ 出现在请求声明里——全行业同律，
 * Anthropic 服务端展开 / OpenAI tool_search_output 注入 / Pydantic with_definitions 同款动作）。
 *
 * - **会话键** = [AgentSessionContext.sessionId]（三条生成路径都已包裹；无上下文〔测试/直调〕不记）。
 * - **会话级生命周期 + 容量封顶**（会话 LRU 32 × 每会话名 LRU 32）：跨 run 存活——历史回放里
 *   已调过的工具名在后续 run 仍被声明（防严格网关拒未声明 tool_use）；淘汰即重搜一次，无害。
 * - 进程内单例（Koin single，经 toolModule 装配；纯内存，同 AgentEventBus 先例）。
 * - 线程安全：所有方法 synchronized（调用点在工具循环/请求组装低频路径，锁成本可忽略）。
 */
class ToolRevealRegistry(
    private val maxSessions: Int = MAX_SESSIONS,
    private val maxNamesPerSession: Int = MAX_NAMES_PER_SESSION,
) {

    private val sessions = LinkedHashMap<String, LinkedHashSet<String>>(16, 0.75f, true)

    /** 把 [toolNames] 记入 [sessionId] 的激活集（本轮命中 ⇒ 下一轮声明进 tools）。 */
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

    /** [sessionId] 的激活集快照（只读消费；未命中 = 空集）。 */
    @Synchronized
    fun revealed(sessionId: String): Set<String> =
        if (sessionId.isBlank()) emptySet() else sessions[sessionId].orEmpty().toSet()

    /** 清空某会话（删除会话时随清，防泄漏；未命中静默）。 */
    @Synchronized
    fun clear(sessionId: String) {
        sessions.remove(sessionId)
    }

    private companion object {
        const val MAX_SESSIONS = 32
        const val MAX_NAMES_PER_SESSION = 32
    }
}
