package com.mine.minechat.core.domain.session

data class StoredRunTerminal(val runId: String, val sessionId: String, val state: String, val payload: String)

interface RunTerminalRepository {
    suspend fun load(): List<StoredRunTerminal>
    suspend fun state(runId: String): String?

    // 主库事务，写回复失败或终态失败时一起回滚。无结果且会话已删除时返回 false。
    suspend fun commit(record: StoredRunTerminal, reply: (suspend () -> Unit)?): Boolean
}
