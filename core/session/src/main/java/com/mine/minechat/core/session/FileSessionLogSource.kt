package com.mine.minechat.core.session

import com.mine.minechat.core.domain.session.SessionLogSource
import com.mine.minechat.core.model.session.SessionEvent
import java.io.File
import kotlinx.serialization.json.Json

/**
 * `SessionLogSource` 的文件实现：读 `<sessionId>.jsonl`（滚动后的旧段 `.jsonl.1` 先读）。
 *
 * 容错口径：**坏行（进程被杀导致的半行、手工编辑损坏）跳过并继续**，绝不抛——
 * 日志是旁路，读它的人（重放工具 / 测试 / M2 投影）不应该被一行坏数据拦住。
 */
class FileSessionLogSource(private val root: File) : SessionLogSource {

    private val json = Json { ignoreUnknownKeys = true }

    private val snapshots = PromptSnapshotStore(root)

    override fun read(sessionId: String): List<SessionEvent> {
        // 段命名：`<sid>.jsonl`（当前）+ `<sid>.<n>.jsonl`（历史段，n 递增）。
        // 段序不重要——读端一律按 seq 升序归并；缺段只表现为空洞，由消费方判。
        val segments = root.listFiles { f ->
            f.isFile && (f.name == "$sessionId.jsonl" ||
                (f.name.startsWith("$sessionId.") && f.name.endsWith(".jsonl")))
        }?.toList() ?: emptyList()
        return segments.flatMap { parse(it) }.sortedBy { it.seq }
    }

    override fun promptSnapshot(hash: String): String? = snapshots.get(hash)

    private fun parse(file: File): List<SessionEvent> = buildList {
        runCatching {
            file.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { line ->
                    if (line.isBlank()) return@forEach
                    runCatching { json.decodeFromString(SessionEvent.serializer(), line) }
                        .onSuccess { add(it) }
                }
            }
        }
    }
}