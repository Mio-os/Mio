package com.mine.mio.feature.chat.viewstate

import com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID
import com.mine.mio.core.domain.remote.NodeStorageLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// 会话滚动位置的寄存口：MessageList 记录/恢复的唯一读写面，operator get/set 与 MutableMap 同形
interface SavedScrollStore {
    operator fun get(sessionId: String): SavedScroll?
    operator fun set(sessionId: String, value: SavedScroll)
    fun remove(sessionId: String)
}

// 滚动位置寄存的实现（按 nodeId 严格分桶）：内存表全量记 + 磁盘记该节点最后所在会话；
// 切节点时先将旧节点在飞写刷回旧桶，再清内存并从新节点磁盘桶恢复（零跨节点覆盖）。
internal class SavedScrollRegistry(
    private val readLastScrollByNode: (String) -> Pair<String, SavedScroll>?,
    private val writeLastScrollByNode: (String, String, SavedScroll) -> Unit,
    private val scope: CoroutineScope,
    private val debounceMillis: Long = WRITE_DEBOUNCE_MS,
    initialNodeId: String = LOCAL_SERVER_NODE_ID,
) : SavedScrollStore {

    // 兼容单测的无 nodeId 简化构造器。
    constructor(
        readLastScroll: () -> Pair<String, SavedScroll>?,
        writeLastScroll: (String, SavedScroll) -> Unit,
        scope: CoroutineScope,
        debounceMillis: Long = WRITE_DEBOUNCE_MS,
    ) : this(
        readLastScrollByNode = { readLastScroll() },
        writeLastScrollByNode = { _, sid, scroll -> writeLastScroll(sid, scroll) },
        scope = scope,
        debounceMillis = debounceMillis,
    )

    private var activeNodeId: String = NodeStorageLayout.normalizeNodeId(initialNodeId)
    private val memory = mutableMapOf<String, SavedScroll>()
    private var currentSessionId: String? = null
    private var pendingWrite: Job? = null

    init {
        readLastScrollByNode(activeNodeId)?.let { (sessionId, scroll) -> memory[sessionId] = scroll }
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
        if (memory[sessionId] == value) return
        memory[sessionId] = value
        if (sessionId != currentSessionId) return
        val node = activeNodeId
        pendingWrite?.cancel()
        pendingWrite = scope.launch {
            delay(debounceMillis)
            if (activeNodeId == node) {
                writeLastScrollByNode(node, sessionId, value)
            }
        }
    }

    fun flush() {
        val sid = currentSessionId ?: return
        if (pendingWrite?.isActive != true) return
        val node = activeNodeId
        pendingWrite?.cancel()
        pendingWrite = null
        memory[sid]?.let { writeLastScrollByNode(node, sid, it) }
    }

    fun switchTo(sessionId: String?) {
        if (sessionId == currentSessionId) return
        pendingWrite?.cancel()
        pendingWrite = null
        currentSessionId = sessionId
    }

    fun switchNode(nextNodeId: String) {
        val normalized = NodeStorageLayout.normalizeNodeId(nextNodeId)
        flush()
        pendingWrite?.cancel()
        pendingWrite = null
        currentSessionId = null
        memory.clear()
        activeNodeId = normalized
        readLastScrollByNode(normalized)?.let { (sessionId, scroll) -> memory[sessionId] = scroll }
    }

    private companion object {
        const val WRITE_DEBOUNCE_MS = 400L
    }
}
