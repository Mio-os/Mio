package com.mine.mio.core.runtime

import com.mine.mio.core.model.log.MineLog
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import com.mine.mio.core.domain.coroutines.runSuspendCatching

// 后台子代理持久化状态快照：落盘 filesDir/subagents/<childSessionId>.json，用于冷启动对账上一代遗留 running 为 lost。
data class SubagentSnapshot(
    val agentId: String,
    val parentSessionId: String,
    val title: String = "",
    val status: String,
    val processInstanceId: String,
    val startedAt: Long,
    val updatedAt: Long,
    val resumedAt: Long? = null,
)

class SubagentSnapshotStore(
    private val dir: File,
    val processInstanceId: String = UUID.randomUUID().toString(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()

    fun markRunning(agentId: String, parentSessionId: String, title: String): SubagentSnapshot = synchronized(lock) {
        val now = clock()
        val previous = readSnapshotLocked(agentId)
        val snapshot = SubagentSnapshot(
            agentId = agentId,
            parentSessionId = parentSessionId,
            title = title,
            status = STATUS_RUNNING,
            processInstanceId = processInstanceId,
            startedAt = previous?.startedAt ?: now,
            updatedAt = now,
            resumedAt = if (previous != null) now else null,
        )
        writeSnapshotLocked(snapshot)
        snapshot
    }

    fun markTerminal(agentId: String, status: String): SubagentSnapshot? = synchronized(lock) {
        val existing = readSnapshotLocked(agentId) ?: return null
        val updated = existing.copy(
            status = status,
            processInstanceId = processInstanceId,
            updatedAt = clock(),
        )
        writeSnapshotLocked(updated)
        updated
    }

    fun get(agentId: String): SubagentSnapshot? = synchronized(lock) {
        readSnapshotLocked(agentId)
    }

    // 冷启动对账：凡记录为 running 但不属于当前进程实例的快照一律标为 lost，并通知调用方写入一次性中断提醒。
    suspend fun reconcileLostOnStartup(onLost: suspend (SubagentSnapshot) -> Unit = {}): List<SubagentSnapshot> {
        val lost = synchronized(lock) {
            if (!dir.isDirectory) return@synchronized emptyList()
            val files = dir.listFiles { file -> file.isFile && file.name.endsWith(".json") }.orEmpty()
            val found = mutableListOf<SubagentSnapshot>()
            val now = clock()
            for (file in files) {
                val parsed = runSuspendCatching { decodeSnapshot(file.readText()) }
                    .onFailure { MineLog.w(TAG, "忽略损坏的子代理快照：${file.name}", it as? Exception) }
                    .getOrNull() ?: continue
                if (parsed.status == STATUS_RUNNING && parsed.processInstanceId != processInstanceId) {
                    val marked = parsed.copy(status = STATUS_LOST, updatedAt = now)
                    writeSnapshotLocked(marked)
                    found += marked
                }
            }
            found.sortedBy { it.startedAt }
        }
        for (snapshot in lost) {
            runSuspendCatching { onLost(snapshot) }
                .onFailure { MineLog.w(TAG, "投递子代理中断提醒失败：${snapshot.agentId}", it as? Exception) }
        }
        return lost
    }

    private fun readSnapshotLocked(agentId: String): SubagentSnapshot? {
        val file = snapshotFile(agentId) ?: return null
        if (!file.isFile) return null
        return runCatching { decodeSnapshot(file.readText()) }.getOrNull()
    }

    private fun writeSnapshotLocked(snapshot: SubagentSnapshot) {
        val target = snapshotFile(snapshot.agentId) ?: return
        dir.mkdirs()
        val temp = File(dir, "${target.name}.tmp-${System.nanoTime()}")
        try {
            temp.writeText(encodeSnapshot(snapshot))
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (e: Exception) {
            temp.delete()
            MineLog.w(TAG, "写入子代理快照失败：${snapshot.agentId}", e)
        }
    }

    private fun encodeSnapshot(s: SubagentSnapshot): String = buildJsonObject {
        put("agentId", s.agentId)
        put("parentSessionId", s.parentSessionId)
        put("title", s.title)
        put("status", s.status)
        put("processInstanceId", s.processInstanceId)
        put("startedAt", s.startedAt)
        put("updatedAt", s.updatedAt)
        if (s.resumedAt != null) put("resumedAt", s.resumedAt) else put("resumedAt", JsonNull)
    }.toString()

    private fun decodeSnapshot(raw: String): SubagentSnapshot {
        val obj: JsonObject = json.parseToJsonElement(raw).jsonObject
        val agentId = obj["agentId"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: error("missing agentId")
        val parentSessionId = obj["parentSessionId"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: error("missing parentSessionId")
        val status = obj["status"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: error("missing status")
        val processInstanceId = obj["processInstanceId"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: error("missing processInstanceId")
        val startedAt = obj["startedAt"]?.jsonPrimitive?.longOrNull ?: error("missing startedAt")
        val updatedAt = obj["updatedAt"]?.jsonPrimitive?.longOrNull ?: startedAt
        val title = obj["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val resumedAt = obj["resumedAt"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.longOrNull
        return SubagentSnapshot(
            agentId = agentId,
            parentSessionId = parentSessionId,
            title = title,
            status = status,
            processInstanceId = processInstanceId,
            startedAt = startedAt,
            updatedAt = updatedAt,
            resumedAt = resumedAt,
        )
    }

    private fun snapshotFile(agentId: String): File? {
        val safe = agentId.trim()
        if (safe.isEmpty() || '/' in safe || '\\' in safe || safe.contains("..")) return null
        return File(dir, "$safe.json")
    }

    companion object {
        const val STATUS_RUNNING = "running"
        const val STATUS_COMPLETED = "completed"
        const val STATUS_ABORTED = "aborted"
        const val STATUS_FAILED = "failed"
        const val STATUS_LOST = "lost"

        private const val TAG = "SubagentSnapshot"
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun formatLostNotice(snapshot: SubagentSnapshot): String {
            val label = snapshot.title.takeIf { it.isNotBlank() }?.let { "「$it」" }.orEmpty()
            return "⚠ 子代理 ${snapshot.agentId}$label 随上次进程退出已中断（状态：lost），当前不再运行。重新派发前请先检查工作区是否已有部分改动。"
        }
    }
}
