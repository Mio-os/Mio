package com.mine.mio.core.runtime

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File

data class ChannelRouteRecord(
    val sessionKey: String,
    val pluginId: String,
    val sessionId: String,
    val chatId: String,
    val threadId: String? = null,
    val lastMessageId: String? = null,
    val updatedAt: Long = 0L,
)

// 宿主私有路由表（filesDir/channel-routes.json）：维护确定性 SessionKey ↔ Mio 会话双向映射，供入站复查与出站原路回投。
class ChannelRouteStore(private val file: File) {

    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private val byKey = LinkedHashMap<String, ChannelRouteRecord>()

    init {
        loadLocked()
    }

    fun bySessionKey(sessionKey: String): ChannelRouteRecord? = synchronized(lock) { byKey[sessionKey] }

    // 同一 Mio 会话若被指定绑定，按最近入站记录精确回投到最近活跃的外部会话。
    fun bySessionId(sessionId: String): ChannelRouteRecord? = synchronized(lock) {
        byKey.values
            .filter { it.sessionId == sessionId }
            .maxByOrNull { it.updatedAt }
    }

    fun countByPlugin(pluginId: String): Int = synchronized(lock) {
        byKey.values.count { it.pluginId == pluginId }
    }

    fun upsert(record: ChannelRouteRecord) = synchronized(lock) {
        byKey[record.sessionKey] = record
        persistLocked()
    }

    fun removeBySessionKey(sessionKey: String): Boolean = synchronized(lock) {
        val removed = byKey.remove(sessionKey) != null
        if (removed) persistLocked()
        removed
    }

    fun removeByPlugin(pluginId: String) = synchronized(lock) {
        val removed = byKey.entries.removeAll { it.value.pluginId == pluginId }
        if (removed) persistLocked()
    }

    fun removeBySession(sessionId: String) = synchronized(lock) {
        val removed = byKey.entries.removeAll { it.value.sessionId == sessionId }
        if (removed) persistLocked()
    }

    private fun loadLocked() {
        if (!file.isFile) return
        val array = runCatching { json.parseToJsonElement(file.readText()) as? JsonArray }.getOrNull() ?: return
        byKey.clear()
        array.forEach { el ->
            val obj = el as? JsonObject ?: return@forEach
            val key = obj["sessionKey"]?.jsonPrimitive?.contentOrNull ?: return@forEach
            val pluginId = obj["pluginId"]?.jsonPrimitive?.contentOrNull ?: return@forEach
            val sessionId = obj["sessionId"]?.jsonPrimitive?.contentOrNull ?: return@forEach
            val chatId = obj["chatId"]?.jsonPrimitive?.contentOrNull ?: return@forEach
            byKey[key] = ChannelRouteRecord(
                sessionKey = key,
                pluginId = pluginId,
                sessionId = sessionId,
                chatId = chatId,
                threadId = (obj["threadId"] as? JsonPrimitive)?.contentOrNull,
                lastMessageId = (obj["lastMessageId"] as? JsonPrimitive)?.contentOrNull,
                updatedAt = obj["updatedAt"]?.jsonPrimitive?.longOrNull ?: 0L,
            )
        }
    }

    private fun persistLocked() {
        runCatching {
            val encoded = buildJsonArray {
                byKey.values.forEach { r ->
                    add(
                        buildJsonObject {
                            put("sessionKey", r.sessionKey)
                            put("pluginId", r.pluginId)
                            put("sessionId", r.sessionId)
                            put("chatId", r.chatId)
                            r.threadId?.let { put("threadId", it) }
                            r.lastMessageId?.let { put("lastMessageId", it) }
                            put("updatedAt", r.updatedAt)
                        },
                    )
                }
            }.toString()
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(encoded)
            if (file.exists()) file.delete()
            if (!tmp.renameTo(file)) {
                file.writeText(encoded)
                tmp.delete()
            }
        }
    }
}
