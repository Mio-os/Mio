package com.mine.minechat.feature.chat

import android.net.Uri
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.SessionRepository

/**
 * 通知深链的落点（2026-09-25 Phase 2）：把「打开某个会话」这条**业务规则**从 app 壳接回来。
 *
 * 为什么在 feature 而不在 app：`app` 是薄壳（只做 DI 装配 + 导航 entryProvider），而「会话存在否 →
 * 归属哪个助手 → 切助手 + 切会话」是聊天域规则；`MainActivity` 只解析出 id 传给导航壳，壳再调本类
 * （`app → feature` 引用，先例 `MainActivity` 引 `feature.logcat`）。
 *
 * 深链协议（`minechat://chat/{sessionId}`）的常量也收在本类：一处定义，通知侧（
 * [com.mine.minechat.feature.chat.notify.ChatGenerationNotifier]）与解析侧（`MainActivity`）共用。
 */
class ChatSessionNavigator(
    private val sessionRepo: SessionRepository,
    private val selection: ChatSelection,
) {

    /**
     * 打开指定会话：会话不存在（已被删）→ 返回 false 静默忽略（通知可能指向一个刚被删掉的会话）。
     * 归属助手一并切到位——走 [ChatSelection.selectSessionInAssistant]（**一笔写盘**：
     * 分两步 `selectAssistant` + `selectSession` 会让两笔异步写盘互踩，见其 KDoc）。
     * 桌面已在该会话时不做事（`_selectedSessionId` 同值不重发射，不触发多余的会话重载）。
     */
    suspend fun open(sessionId: String): Boolean {
        val session = sessionRepo.getById(sessionId) ?: return false
        selection.selectSessionInAssistant(session.assistantId, session.id)
        return true
    }

    companion object {
        const val SCHEME = "minechat"
        const val HOST = "chat"

        /** 组装 `minechat://chat/{sessionId}`（manifest 的 VIEW/BROWSABLE 过滤器收在 MainActivity 上）。 */
        fun sessionUri(sessionId: String): Uri = Uri.parse("$SCHEME://$HOST/$sessionId")
    }
}