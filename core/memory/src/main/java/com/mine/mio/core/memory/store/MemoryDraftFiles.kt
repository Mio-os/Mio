package com.mine.mio.core.memory.store

import com.mine.mio.core.memory.dao.MemoryFileDao
import com.mine.mio.core.memory.entity.MemoryFileEntity

internal data class FileKey(val type: String, val owner: String, val category: String, val name: String)
internal val MemoryFileEntity.key get() = FileKey(scopeType, scopeId, category, name)

// Each run sees its own writes. The original row is retained for the transaction's version check.
internal class MemoryDraftFiles(private val live: MemoryFileDao) : MemoryFileDao by live {
    val originals = mutableMapOf<FileKey, MemoryFileEntity?>()
    val writes = linkedMapOf<FileKey, MemoryFileEntity?>()

    override suspend fun getFile(scopeType: String, scopeId: String, category: String, name: String): MemoryFileEntity? {
        val key = FileKey(scopeType, scopeId, category, name)
        if (key in writes) return writes[key]
        if (key !in originals) originals[key] = live.getFile(scopeType, scopeId, category, name)
        return originals[key]
    }

    override suspend fun getByScope(scopeType: String, scopeId: String): List<MemoryFileEntity> {
        val files = live.getByScope(scopeType, scopeId).associateByTo(linkedMapOf()) { it.key }
        for ((key, row) in writes) {
            if (key.type == scopeType && key.owner == scopeId) {
                if (row == null) files.remove(key) else files[key] = row
            }
        }
        return files.values.sortedBy { it.name }
    }

    override suspend fun upsert(entity: MemoryFileEntity) { writes[entity.key] = entity }

    override suspend fun delete(scopeType: String, scopeId: String, category: String, name: String) {
        writes[FileKey(scopeType, scopeId, category, name)] = null
    }

    override suspend fun replaceRenamed(oldName: String, entity: MemoryFileEntity) {
        upsert(entity)
        delete(entity.scopeType, entity.scopeId, entity.category, oldName)
    }
}
