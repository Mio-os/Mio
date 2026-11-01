package com.mine.minechat.core.agent

import java.util.concurrent.ConcurrentHashMap

/**
 * 会话级 inbox 注册表（甲-1，DSH 同构）：**队列属于会话运行时，不属于某一轮循环**。
 *
 * 为什么要有它：循环是 per-run 的（一轮结束就销毁），而插话/排队必须**跨 run 存活**，
 * 否则「用户撤回」时队列可能已经随循环死了 —— 这正是我们踩到的"假撤回"。
 *
 * 用法（DSH 的做法是 Agent 持有 inbox）：
 * - 运行时（kernel）持有本表；UI 的 steer/undo/followUp 都打到表上；
 * - 循环启动时 `of(sessionId)` 拿到同一个实例（不是新建），因此它消费的就是 UI 在改的那份。
 */
class SessionInboxRegistry {

    private val inboxes = ConcurrentHashMap<String, SessionInbox>()

    fun of(sessionId: String): SessionInbox = inboxes.getOrPut(sessionId) { SessionInbox() }

    /** 会话销毁时释放（删会话 / 退出）。 */
    fun release(sessionId: String) {
        inboxes.remove(sessionId)
    }

    fun snapshot(): Map<String, SessionInbox> = inboxes.toMap()
}