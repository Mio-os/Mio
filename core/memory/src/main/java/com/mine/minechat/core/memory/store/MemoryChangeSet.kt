package com.mine.minechat.core.memory.store

import com.mine.minechat.core.memory.dao.MemoryChangeDao
import com.mine.minechat.core.memory.entity.MemoryChangeEntity
import java.util.UUID
import com.mine.minechat.core.memory.entity.MemoryFileEntity
import com.mine.minechat.core.model.MemoryFile

internal data class Evidence(val session: String = "", val message: String = "", val file: String = "", val at: Long = 0)
internal data class FactEdit(val key: FileKey, val line: String, val added: Boolean)

internal fun factEdits(key: FileKey, old: MemoryFileEntity?, new: MemoryFileEntity?): List<FactEdit> {
    fun facts(row: MemoryFileEntity?) = row?.let { MemoryFrontmatter.parse(it.content).body }
        .orEmpty().lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.groupingBy { it }.eachCount()
    val before = facts(old)
    val after = facts(new)
    val edits = (before.keys + after.keys).mapNotNull { line ->
        val delta = (after[line] ?: 0) - (before[line] ?: 0)
        if (delta == 0) null else FactEdit(key, line, delta > 0)
    }
    return edits.ifEmpty {
        if (old?.content == new?.content) emptyList() else listOf(FactEdit(key, "", new != null))
    }
}

internal class MemoryChangeSet(val run: String) {
    private data class Origin(val source: Evidence, val forget: Boolean)
    private val origins = mutableMapOf<FactEdit, Origin>()

    fun note(edits: List<FactEdit>, source: Evidence, forget: Boolean) {
        edits.forEach { origins[it] = Origin(source, forget && !it.added) }
    }

    suspend fun rows(edits: List<FactEdit>, time: Long, journal: MemoryChangeDao): List<MemoryChangeEntity> {
        val removed = edits.filterNot { it.added }.associateWith { edit ->
            val key = edit.key
            journal.latest(key.type, key.owner, key.category, key.name, MemoryFile.versionOf(edit.line))
        }
        val lineages = removed.mapValues { (_, row) -> row?.lineage ?: UUID.randomUUID().toString() }
        return edits.map { edit ->
            val origin = origins[edit] ?: origins.entries.last { it.key.key == edit.key }.value
            val key = edit.key
            val peer = edits.firstOrNull {
                edit.line.isNotBlank() && it.line == edit.line && it.added != edit.added && it.key.type != key.type
            }
            val prior = removed[edit] ?: peer?.let(removed::get)
            if (!edit.added && origin.source.at > 0 && (prior?.sourceAt ?: 0) > origin.source.at) {
                throw MemoryVersionConflict(key.name + "，已有更新的来源，请保留较新的约定")
            }
            val action = when {
                origin.forget -> "已遗忘"
                peer != null && edit.added -> "从" + scopeLabel(peer.key.type) + "移入"
                peer != null -> "移至" + scopeLabel(peer.key.type)
                edit.line.isEmpty() -> "更新文件"
                edit.added -> "写入"
                else -> "移除"
            }
            MemoryChangeEntity(runId = run, at = time, scopeType = key.type, scopeId = key.owner,
                category = key.category, fileName = key.name, operation = action,
                summary = if (origin.forget) "" else edit.line, factKey = MemoryFile.versionOf(edit.line),
                sourceSession = origin.source.session, sourceMessage = origin.source.message, sourceFile = origin.source.file,
                sourceAt = maxOf(origin.source.at, prior?.sourceAt ?: 0), forgotten = origin.forget,
                lineage = lineages[edit] ?: peer?.let(lineages::get) ?: UUID.randomUUID().toString())
        }
    }

    private fun scopeLabel(type: String) = when (type) {
        "SESSION" -> "会话"
        "ASSISTANT" -> "助手"
        else -> "全局"
    }
}
