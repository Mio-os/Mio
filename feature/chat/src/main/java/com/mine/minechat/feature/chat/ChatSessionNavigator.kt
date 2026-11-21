package com.mine.minechat.feature.chat

import android.net.Uri
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.SessionRepository

// 通知深链的落点：「打开某个会话」业务规则收在 feature（app 是薄壳，只解析出 id 传给导航壳）。
// 深链协议 minechat://chat/{sessionId} 的常量也收在本类：通知侧与解析侧共用。
class ChatSessionNavigator(
    private val sessionRepo: SessionRepository,
    private val selection: ChatSelection,
) {

    // 打开指定会话：会话不存在（已被删）→ 返回 false 静默忽略（通知可能指向刚被删的会话）。
    // 归属助手一并切到位——走 selectSessionInAssistant（一笔写盘，分两步会让两笔异步写盘互踩）。
    // 桌面已在该会话时不做事（同值不重发射，不触发多余的会话重载）。
    suspend fun open(sessionId: String): Boolean {
        val session = sessionRepo.getById(sessionId) ?: return false
        selection.selectSessionInAssistant(session.assistantId, session.id)
        return true
    }

    companion object {
        const val SCHEME = "minechat"
        const val HOST = "chat"

        // 组装 minechat://chat/{sessionId}（manifest 的 VIEW/BROWSABLE 过滤器收在 MainActivity 上）。
        fun sessionUri(sessionId: String): Uri = Uri.parse("$SCHEME://$HOST/$sessionId")
    }
}