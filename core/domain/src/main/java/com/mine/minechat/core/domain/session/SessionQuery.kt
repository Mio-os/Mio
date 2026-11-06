package com.mine.minechat.core.domain.session

// 会话检索命中（#72 M3 session_search）：跨会话消息全文的一条结果。
data class SessionQueryHit(
    val sessionId: String,
    val sessionTitle: String,
    val messageId: String,
    val role: String,
    // 命中所在分片类型（text/thinking/tool/…）——工具结果里的命中与正文命中同样可查
    val partType: String,
    // 围绕关键词的窗口片段
    val snippet: String,
)

// 会话检索口：模型查自己的历史——消息全文（跨会话）+ 本会话事件日志。
interface SessionQuery {

    // 消息全文检索；sessionId 空 = 全部会话；按时间倒序取前 limit 条。
    suspend fun searchMessages(query: String, sessionId: String?, limit: Int): List<SessionQueryHit>

    // 本会话事件日志检索（payload 文本包含 query，忽略大小写；保最近 limit 条）；无日志装配 = 空表。
    suspend fun searchEvents(sessionId: String, query: String, limit: Int): List<String>
}

// LIKE 通配转义（实现侧共用）：把输入里的 % _ \ 转成字面量，配 SQL ESCAPE '\' 使用。
fun escapeLikePattern(raw: String): String = buildString {
    for (ch in raw) {
        when (ch) {
            '%', '_', '\\' -> append('\\')
        }
        append(ch)
    }
}

// 命中片段（实现侧共用）：围绕 query 首次出现位置取窗口；前截断加省略头、后截断加省略尾；换行压平。
fun buildSnippet(text: String, query: String, window: Int = 60): String {
    val body = text.replace('\n', ' ')
    val idx = body.indexOf(query, ignoreCase = true)
    if (idx < 0) return body.take(window * 2)
    val start = (idx - window).coerceAtLeast(0)
    val end = (idx + query.length + window).coerceAtMost(body.length)
    return (if (start > 0) "…" else "") + body.substring(start, end) + (if (end < body.length) "…" else "")
}