package com.mine.minechat.core.agent

import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Agent 的**输入邮箱**（M1）：外部随时可投递、循环在步边界领取。
 *
 * 为什么不是「调用时传参」：调用式循环（旧 `ChatGenerationRunner`）的输入只在起点存在，
 * 中途插话只能取消重来。邮箱把「输入」变成可随时追加的事实（steer / 后台作业回报 / 定时唤醒同一条路）。
 *
 * 语义：
 * - [offer] 任意线程可调，无锁（ConcurrentLinkedQueue）；
 * - [drain] 由循环在**步边界**调用，一次取走全部（顺序 = 投递顺序）；
 * - 不阻塞、不丢（进程内）。
 */
class AgentInbox {

    private val queue = ConcurrentLinkedQueue<com.mine.minechat.core.model.PromptMessage>()

    fun offer(message: com.mine.minechat.core.model.PromptMessage) {
        queue.add(message)
    }

    fun offerAll(messages: List<com.mine.minechat.core.model.PromptMessage>) {
        messages.forEach { queue.add(it) }
    }

    fun drain(): List<com.mine.minechat.core.model.PromptMessage> = buildList {
        while (true) {
            val next = queue.poll() ?: break
            add(next)
        }
    }

    fun isEmpty(): Boolean = queue.isEmpty()
}