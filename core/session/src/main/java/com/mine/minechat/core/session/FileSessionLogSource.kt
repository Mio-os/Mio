package com.mine.minechat.core.session

import com.mine.minechat.core.domain.session.SessionLogSource
import com.mine.minechat.core.model.session.SessionEvent
import java.io.File
import kotlinx.serialization.json.Json

// SessionLogSource 的文件实现：读 <sessionId>.jsonl（含滚动旧段，按 seq 归并）；坏行跳过不抛。
class FileSessionLogSource(private val root: File) : SessionLogSource {

    private val json = Json { ignoreUnknownKeys = true }

    private val index = SessionLogIndex(root, json)
    override fun observe(sessionId: String) = index.observe(sessionId)
    override fun pageBefore(sessionId: String, before: com.mine.minechat.core.domain.session.IndexedSessionEvent?, limit: Int) =
        index.pageBefore(sessionId, before, limit)
    override fun detail(sessionId: String, entry: com.mine.minechat.core.domain.session.IndexedSessionEvent) = index.detail(sessionId, entry)

    private val snapshots = PromptSnapshotStore(root)

    override fun read(sessionId: String): List<SessionEvent> {
        // 段序不重要：读端按 seq 升序归并；缺段表现为空洞，由消费方判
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