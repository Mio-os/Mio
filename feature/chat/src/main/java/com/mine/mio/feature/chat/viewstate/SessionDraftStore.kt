package com.mine.mio.feature.chat.viewstate

import com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID
import com.mine.mio.core.domain.remote.NodeStorageLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// 按节点分桶、按会话持久化输入草稿寄存体（与 SavedScrollRegistry 同构）：
// - 每次写盘均显式绑定所属 nodeId，切节点先将旧节点待落盘草稿刷入旧桶，再切换内存加载新桶（绝不清空旧节点磁盘草稿）。
internal class SessionDraftStore(
    private val readAllByNode: (String) -> Map<String, String> = { emptyMap() },
    private val writeByNode: (String, String, String) -> Unit = { _, _, _ -> },
    private val deleteByNode: (String, String) -> Unit = { _, _ -> },
    private val clearDiskByNode: (String) -> Unit = {},
    private val scope: CoroutineScope? = null,
    private val debounceMillis: Long = WRITE_DEBOUNCE_MS,
    initialNodeId: String = LOCAL_SERVER_NODE_ID,
) {
    // 兼容单测使用的无 nodeId 简化构造器。
    constructor(
        readAll: () -> Map<String, String> = { emptyMap() },
        write: (String, String) -> Unit = { _, _ -> },
        delete: (String) -> Unit = {},
        clearDisk: () -> Unit = {},
        scope: CoroutineScope? = null,
        debounceMillis: Long = WRITE_DEBOUNCE_MS,
    ) : this(
        readAllByNode = { readAll() },
        writeByNode = { _, sid, text -> write(sid, text) },
        deleteByNode = { _, sid -> delete(sid) },
        clearDiskByNode = { clearDisk() },
        scope = scope,
        debounceMillis = debounceMillis,
    )

    private var activeNodeId: String = NodeStorageLayout.normalizeNodeId(initialNodeId)
    private val memory = LinkedHashMap<String, String>()
    private val pendingJobs = mutableMapOf<String, Job>()
    private val dirty = mutableSetOf<String>()

    init {
        seedFromDisk(activeNodeId)
    }

    private fun seedFromDisk(nodeId: String) {
        memory.clear()
        for ((sid, text) in readAllByNode(nodeId)) {
            if (sid.isNotBlank() && text.isNotBlank()) memory[sid] = text
        }
    }

    operator fun get(sessionId: String): String? = memory[sessionId]

    operator fun set(sessionId: String?, value: String) {
        if (sessionId.isNullOrBlank()) return
        val node = activeNodeId
        if (value.isBlank()) {
            pendingJobs.remove(sessionId)?.cancel()
            dirty.remove(sessionId)
            val prev = memory.put(sessionId, "")
            if (prev != null && prev.isNotBlank()) deleteByNode(node, sessionId)
            return
        }
        if (memory[sessionId] == value) return
        memory[sessionId] = value
        trimIfNeeded(node)
        val s = scope
        if (s == null || debounceMillis <= 0L) {
            dirty.remove(sessionId)
            writeByNode(node, sessionId, value)
            return
        }
        dirty += sessionId
        pendingJobs.remove(sessionId)?.cancel()
        pendingJobs[sessionId] = s.launch {
            delay(debounceMillis)
            pendingJobs.remove(sessionId)
            if (activeNodeId == node && dirty.remove(sessionId)) {
                memory[sessionId]?.let { writeByNode(node, sessionId, it) }
            }
        }
    }

    fun flush(sessionId: String? = null) {
        val node = activeNodeId
        val targets = if (sessionId != null) listOfNotNull(sessionId.takeIf { it in dirty }) else dirty.toList()
        for (sid in targets) {
            pendingJobs.remove(sid)?.cancel()
            dirty.remove(sid)
            val text = memory[sid]
            if (text.isNullOrBlank()) deleteByNode(node, sid) else writeByNode(node, sid, text)
        }
    }

    fun remove(sessionId: String) {
        val node = activeNodeId
        pendingJobs.remove(sessionId)?.cancel()
        dirty.remove(sessionId)
        val existed = memory.remove(sessionId) != null
        if (existed) deleteByNode(node, sessionId)
    }

    fun remove(sessionId: String, expectedValue: String): Boolean {
        if (memory[sessionId] != expectedValue) return false
        remove(sessionId)
        return true
    }

    /**
     * 节点切换：先把旧节点待落盘草稿刷回旧桶，再切至新节点并从新桶加载（绝不删除旧节点磁盘草稿）。
     */
    fun switchNode(nextNodeId: String) {
        val normalized = NodeStorageLayout.normalizeNodeId(nextNodeId)
        flush()
        pendingJobs.values.forEach { it.cancel() }
        pendingJobs.clear()
        dirty.clear()
        activeNodeId = normalized
        seedFromDisk(normalized)
    }

    fun clearAll() {
        val node = activeNodeId
        pendingJobs.values.forEach { it.cancel() }
        pendingJobs.clear()
        dirty.clear()
        memory.clear()
        clearDiskByNode(node)
    }

    private fun trimIfNeeded(node: String) {
        while (memory.size > MAX_PERSISTED_DRAFTS) {
            val eldest = memory.keys.firstOrNull() ?: break
            pendingJobs.remove(eldest)?.cancel()
            dirty.remove(eldest)
            memory.remove(eldest)
            deleteByNode(node, eldest)
        }
    }

    companion object {
        const val WRITE_DEBOUNCE_MS = 300L
        const val MAX_PERSISTED_DRAFTS = 32
    }
}
