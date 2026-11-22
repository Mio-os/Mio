package com.mine.minechat.core.kernel

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// 会话在飞轮相位注册表（AgentKernel 的内部件）：给 UI 派发 KernelLive。
internal class KernelLiveRegistry {

    private val lock = Any()
    private val lives = ConcurrentHashMap<String, MutableStateFlow<KernelLive?>>()

    // 该会话的在飞轮相位（UI 唯一派生源；null = 无在飞）。
    fun liveFor(sessionId: String): StateFlow<KernelLive?> =
        lives.getOrPut(sessionId) { MutableStateFlow(null) }.asStateFlow()

    // run 开跑：建在飞态（带 UI 气泡锚）。
    fun start(sessionId: String, runId: RunId, replyId: String?) {
        synchronized(lock) {
            lives.getOrPut(sessionId) { MutableStateFlow(null) }.value = KernelLive(runId = runId, replyId = replyId)
        }
    }

    // run 终局：只清自己那条，不误伤后继 run。
    fun end(sessionId: String, runId: RunId) {
        synchronized(lock) {
            val flow = lives[sessionId] ?: return
            if (flow.value?.runId == runId) flow.value = null
        }
    }

    // 会话删除：整条清。
    fun forget(sessionId: String) {
        synchronized(lock) {
            lives.remove(sessionId)?.let { it.value = null }
        }
    }

    // 事实翻转（在飞 run 存在才生效；迟到上报自然丢弃）。
    fun update(sessionId: String, runId: RunId, transform: (KernelLive) -> KernelLive) {
        synchronized(lock) {
            val flow = lives[sessionId] ?: return
            val cur = flow.value ?: return
            if (cur.runId == runId) flow.value = transform(cur)
        }
    }
}
