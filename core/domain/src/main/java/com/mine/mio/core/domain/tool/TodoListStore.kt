package com.mine.mio.core.domain.tool

import com.mine.mio.core.model.TodoItem
import com.mine.mio.core.model.TodoPriority
import com.mine.mio.core.model.TodoStatus
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.readStreamBounded
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

// 会话级待办只读观察面：本机直连 TodoListStore，远端经统一 SSE 事件流 + 状态盒投影。
interface SessionTodoSource {
    fun list(sessionId: String): Flow<List<TodoItem>>
    suspend fun preload(sessionId: String)
}

// 任务清单存储：按会话 id 隔离的 StateFlow；dir 非空则落盘持久（tmp+rename 原子写）。
// 写方 = todo_write 工具；读方 = todo_read 与聊天输入区。
class TodoListStore(
    private val dir: File? = null,
    scope: CoroutineScope? = null,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : SessionTodoSource {

    private val lists = mutableMapOf<String, MutableStateFlow<List<TodoItem>>>()
    private val loaded = mutableSetOf<String>()
    private val expiry = CompletionExpiry(scope, lists, nowMs, ::expire)

    init {
        scope?.launch {
            dir?.listFiles { file -> file.isFile && file.name.endsWith(".json") }?.forEach { file ->
                synchronized(lists) { ensureLoaded(file.nameWithoutExtension, onlyCompleted = true) }
            }
        }
    }

    // 会话级清单流（首次访问即建空表；有 dir 时首访懒加载）。
    override fun list(sessionId: String): StateFlow<List<TodoItem>> = synchronized(lists) {
        ensureLoaded(sessionId)
        lists.getOrPut(sessionId) { MutableStateFlow(emptyList()) }
    }

    // IO 预加载：切会话时后台先读盘，UI 侧 list 命中后不再主线程读盘；幂等。
    override suspend fun preload(sessionId: String) = withContext(Dispatchers.IO) {
        synchronized(lists) { ensureLoaded(sessionId) }
    }

    // 整表替换（新表即真相），有 dir 时立即落盘。
    fun replace(sessionId: String, items: List<TodoItem>) {
        synchronized(lists) {
            ensureLoaded(sessionId)
            val completedAt = if (items.isComplete()) expiry.completedAt(sessionId) ?: nowMs() else null
            expiry.update(sessionId, completedAt)
            lists.getOrPut(sessionId) { MutableStateFlow(emptyList()) }.value = items
            persist(sessionId, items, completedAt)
        }
    }

    // 清空（工具收到空表 = 收工清单）。
    fun clear(sessionId: String) = replace(sessionId, emptyList())

    // 会话删除联动：丢弃内存清单 + 删落盘文件（含半写临时文件）。
    fun delete(sessionId: String) {
        synchronized(lists) {
            expiry.update(sessionId, null)
            expire(sessionId)
            lists.remove(sessionId)
            loaded.remove(sessionId)
        }
    }

    private fun expire(sessionId: String) {
        lists[sessionId]?.value = emptyList()
        val target = file(sessionId) ?: return
        target.delete()
        File(target.parentFile, "${target.name}.tmp").delete()
    }

    private fun ensureLoaded(sessionId: String, onlyCompleted: Boolean = false) {
        val target = file(sessionId) ?: return
        if (sessionId in loaded) return
        val json = if (target.isFile) runCatching {
            val text = target.inputStream().use { readStreamBounded(it, MAX_TODO_FILE_BYTES) }.toString(Charsets.UTF_8)
            Json.parseToJsonElement(text).jsonObject
        }.getOrNull() else null
        val items = json?.let { runCatching { parse(it) }.getOrNull() }.orEmpty()
        val complete = items.isComplete()
        if (onlyCompleted && !complete) return
        loaded += sessionId
        if (complete) {
            val savedTime = (json?.get("completedAt") as? JsonPrimitive)?.longOrNull
            val completedAt = savedTime ?: nowMs()
            if (expiry.isExpired(completedAt)) {
                expire(sessionId)
                return
            }
            if (savedTime == null) persist(sessionId, items, completedAt)
            expiry.update(sessionId, completedAt)
        }
        if (items.isNotEmpty()) lists.getOrPut(sessionId) { MutableStateFlow(emptyList()) }.value = items
    }

    private fun file(sessionId: String): File? {
        val base = dir ?: return null
        val safe = sanitizeSessionFileId(sessionId)
        return File(base, "$safe.json")
    }

    private fun List<TodoItem>.isComplete(): Boolean =
        isNotEmpty() && all { it.status == TodoStatus.COMPLETED || it.status == TodoStatus.SKIPPED }

    private fun persist(sessionId: String, items: List<TodoItem>, completedAt: Long?) {
        val target = file(sessionId) ?: return
        runCatching {
            target.parentFile?.mkdirs()
            val json = buildJsonObject {
                completedAt?.let { put("completedAt", it) }
                put(
                    "items",
                    buildJsonArray {
                        items.forEach { item ->
                            add(buildJsonObject {
                                put("text", item.text); put("status", item.status.name)
                                put("priority", item.priority.name)
                            })
                        }
                    },
                )
            }.toString()
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(json)
            if (!tmp.renameTo(target)) {
                target.delete()
                tmp.renameTo(target)
            }
        }.onFailure { err ->
            MineLog.w(TAG, "persist todo list failed: sessionId=$sessionId", err)
        }
    }

    private fun parse(json: JsonObject): List<TodoItem> =
        json["items"]?.jsonArray?.map { element ->
            val obj = element.jsonObject
            val text = obj["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val status = obj["status"]?.jsonPrimitive?.contentOrNull
                ?.let { runCatching { TodoStatus.valueOf(it) }.getOrNull() } ?: TodoStatus.PENDING
            // 旧盘文件无 priority → 缺省 MEDIUM
            val priority = obj["priority"]?.jsonPrimitive?.contentOrNull
                ?.let { runCatching { TodoPriority.valueOf(it) }.getOrNull() } ?: TodoPriority.MEDIUM
            TodoItem(text = text, status = status, priority = priority)
        }.orEmpty()

    companion object {
        private const val TAG = "TodoListStore"
        private const val MAX_TODO_FILE_BYTES = 4 * 1024 * 1024

        internal fun sanitizeSessionFileId(raw: String): String {
            val cleaned = raw.trim()
                .map { ch -> if (ch.isLetterOrDigit() || ch == '_' || ch == '-' || ch == '.') ch else '_' }
                .joinToString("")
                .trimStart('.')
                .trimEnd('.')
                .take(128)
            return if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") "default" else cleaned
        }
    }
}
