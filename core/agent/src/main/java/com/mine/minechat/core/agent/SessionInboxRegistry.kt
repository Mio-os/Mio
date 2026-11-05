package com.mine.minechat.core.agent

import java.util.concurrent.ConcurrentHashMap

// 会话级 inbox 注册表：队列属于会话运行时、跨 run 存活；内核持有，UI 与循环共用同一实例。
class SessionInboxRegistry {

    private val inboxes = ConcurrentHashMap<String, SessionInbox>()

    fun of(sessionId: String): SessionInbox = inboxes.getOrPut(sessionId) { SessionInbox() }

    // 会话销毁时释放（删会话 / 退出）。
    fun release(sessionId: String) {
        inboxes.remove(sessionId)
    }

    fun snapshot(): Map<String, SessionInbox> = inboxes.toMap()
}