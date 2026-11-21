package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.MessagePartDao
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.SessionLogSource
import com.mine.minechat.core.domain.session.SessionQuery
import com.mine.minechat.core.domain.session.SessionQueryHit
import com.mine.minechat.core.domain.session.buildSnippet
import com.mine.minechat.core.domain.session.escapeLikePattern

// 会话检索实现（#72 M3）：消息全文 = message_part.content LIKE（跨会话 JOIN message 取归属）；
// 事件日志 = SessionLogSource 读口按 payload 文本过滤。标题按命中会话去重解析。
class SessionQueryImpl(
    private val partDao: MessagePartDao,
    private val sessionRepo: SessionRepository,
    private val logSource: SessionLogSource?,
) : SessionQuery {

    override suspend fun searchMessages(query: String, sessionId: String?, limit: Int): List<SessionQueryHit> {
        val pattern = "%" + escapeLikePattern(query) + "%"
        val rows = partDao.searchContent(pattern, sessionId?.takeIf { it.isNotBlank() }, limit)
        if (rows.isEmpty()) return emptyList()
        val titles = rows.map { it.sessionId }.distinct().associateWith { sessionRepo.getById(it)?.title ?: it }
        return rows.map { row ->
            SessionQueryHit(
                sessionId = row.sessionId,
                sessionTitle = titles[row.sessionId] ?: row.sessionId,
                messageId = row.messageId,
                role = row.role,
                partType = row.partType,
                snippet = buildSnippet(row.content, query),
            )
        }
    }

    override suspend fun searchEvents(sessionId: String, query: String, limit: Int): List<String> {
        val source = logSource ?: return emptyList()
        return source.read(sessionId)
            .filter { it.payload.toString().contains(query, ignoreCase = true) }
            .takeLast(limit)
            .map { "seq=${it.seq} ${it.type} ${it.payload.toString().take(EVENT_LINE_MAX)}" }
    }

    companion object {
        // 事件行 payload 截断（tool_result 已在采集端截 2K；此处再防 prompt_assembled 等大载荷）
        const val EVENT_LINE_MAX = 300
    }
}