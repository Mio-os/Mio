package com.mine.mio.feature.chat.viewstate

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// 按会话持久化输入草稿寄存体（与 SavedScrollRegistry 同构）：
// - 冷启动同步 seed 全量非空草稿，切会话/重启即时恢复；
// - 输入停顿 300ms 尾随去抖写盘；清空即删；切会话/退后台 flush 补写；删会话同步清盘。
internal class SessionDraftStore(
    readAll: () -> Map<String, String> = { emptyMap() },
    private val write: (String, String) -> Unit = { _, _ -> },
    private val delete: (String) -> Unit = {},
    private val clearDisk: () -> Unit = {},
    private val scope: CoroutineScope? = null,
    private val debounceMillis: Long = WRITE_DEBOUNCE_MS,
) {
    private val memory = LinkedHashMap<String, String>().apply {
        for ((sid, text) in readAll()) {
            if (sid.isNotBlank() && text.isNotBlank()) put(sid, text)
        }
    }
    private val pendingJobs = mutableMapOf<String, Job>()
    private val dirty = mutableSetOf<String>()

    operator fun get(sessionId: String): String? = memory[sessionId]

    // 同步更新内存并按去抖/即时策略写盘：空白草稿立刻清盘（内存留空串以区分「未删空草稿」与「已驱逐会话」），非空停顿 300ms 落盘。
    operator fun set(sessionId: String?, value: String) {
        if (sessionId.isNullOrBlank()) return
        if (value.isBlank()) {
            pendingJobs.remove(sessionId)?.cancel()
            dirty.remove(sessionId)
            val prev = memory.put(sessionId, "")
            if (prev != null && prev.isNotBlank()) delete(sessionId)
            return
        }
        if (memory[sessionId] == value) return
        memory[sessionId] = value
        trimIfNeeded()
        val s = scope
        if (s == null || debounceMillis <= 0L) {
            dirty.remove(sessionId)
            write(sessionId, value)
            return
        }
        dirty += sessionId
        pendingJobs.remove(sessionId)?.cancel()
        pendingJobs[sessionId] = s.launch {
            delay(debounceMillis)
            pendingJobs.remove(sessionId)
            if (dirty.remove(sessionId)) {
                memory[sessionId]?.let { write(sessionId, it) }
            }
        }
    }

    // 立即落盘（切会话/退后台时补写全部待落盘草稿）。
    fun flush(sessionId: String? = null) {
        val targets = if (sessionId != null) listOfNotNull(sessionId.takeIf { it in dirty }) else dirty.toList()
        for (sid in targets) {
            pendingJobs.remove(sid)?.cancel()
            dirty.remove(sid)
            val text = memory[sid]
            if (text.isNullOrBlank()) delete(sid) else write(sid, text)
        }
    }

    fun remove(sessionId: String) {
        pendingJobs.remove(sessionId)?.cancel()
        dirty.remove(sessionId)
        val existed = memory.remove(sessionId) != null
        if (existed) delete(sessionId)
    }

    fun remove(sessionId: String, expectedValue: String): Boolean {
        if (memory[sessionId] != expectedValue) return false
        remove(sessionId)
        return true
    }

    fun clearAll() {
        pendingJobs.values.forEach { it.cancel() }
        pendingJobs.clear()
        dirty.clear()
        memory.clear()
        clearDisk()
    }

    private fun trimIfNeeded() {
        while (memory.size > MAX_PERSISTED_DRAFTS) {
            val eldest = memory.keys.firstOrNull() ?: break
            remove(eldest)
        }
    }

    companion object {
        const val WRITE_DEBOUNCE_MS = 300L
        const val MAX_PERSISTED_DRAFTS = 32
    }
}
