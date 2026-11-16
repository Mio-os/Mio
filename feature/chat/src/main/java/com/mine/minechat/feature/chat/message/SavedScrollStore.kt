package com.mine.minechat.feature.chat.message

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// 会话滚动位置的寄存口：MessageList 记录/恢复的唯一读写面，operator get/set 与 MutableMap 同形
interface SavedScrollStore {
    // 该会话的记忆位置；无记忆 → null（调用方按「无记忆 → 收敛钉底」处理）
    operator fun get(sessionId: String): SavedScroll?

    // 记录该会话的当前位置（高频：每次布局变化都调，实现方自行去抖）
    operator fun set(sessionId: String, value: SavedScroll)

    // 会话删除时丢弃其记忆位置（内存/在飞写一并清掉）
    fun remove(sessionId: String)
}

// 滚动位置寄存的实现（internal，进程级单例）：内存表全量记 + 磁盘只记最后所在会话
//（400ms 尾随去抖、切走取消在飞写）；构造期同步 seed 最后所在会话位置，冷启动首帧即命中
internal class SavedScrollRegistry(
    private val readLastScroll: () -> Pair<String, SavedScroll>?,
    private val writeLastScroll: (String, SavedScroll) -> Unit,
    private val scope: CoroutineScope,
    // 尾随去抖窗口（单测注入短值）
    private val debounceMillis: Long = WRITE_DEBOUNCE_MS,
) : SavedScrollStore {

    private val memory = mutableMapOf<String, SavedScroll>()

    // 当前显示会话（唯一落盘判据）；null / "" = 新聊天槽位
    private var currentSessionId: String? = null

    private var pendingWrite: Job? = null

    init {
        readLastScroll()?.let { (sessionId, scroll) -> memory[sessionId] = scroll }
    }

    override fun get(sessionId: String): SavedScroll? = memory[sessionId]

    override fun remove(sessionId: String) {
        memory.remove(sessionId)
        if (sessionId == currentSessionId) {
            pendingWrite?.cancel()
            pendingWrite = null
            currentSessionId = null
        }
    }

    override fun set(sessionId: String, value: SavedScroll) {
        // 同值早退：布局每帧都推同一个位置，不早退会让去抖被同值发射无限推迟
        if (memory[sessionId] == value) return
        memory[sessionId] = value
        if (sessionId != currentSessionId) return
        pendingWrite?.cancel()
        pendingWrite = scope.launch {
            delay(debounceMillis)
            writeLastScroll(sessionId, value)
        }
    }

    fun flush() {
        val sid = currentSessionId ?: return
        if (pendingWrite?.isActive != true) return
        pendingWrite?.cancel()
        pendingWrite = null
        memory[sid]?.let { writeLastScroll(sid, it) }
    }

    // 通知「当前显示会话已变」（ChatSessionManager 切壳 / 收养时调用）
    fun switchTo(sessionId: String?) {
        if (sessionId == currentSessionId) return
        pendingWrite?.cancel()
        pendingWrite = null
        currentSessionId = sessionId
    }

    private companion object {
        // 尾随去抖窗口：甩动中不写、停手 400ms 落一笔
        const val WRITE_DEBOUNCE_MS = 400L
    }
}