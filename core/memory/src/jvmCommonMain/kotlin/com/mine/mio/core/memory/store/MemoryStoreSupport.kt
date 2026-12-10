package com.mine.mio.core.memory.store

import com.mine.mio.core.memory.dao.MemoryFileDao
import com.mine.mio.core.memory.entity.MemoryFileEntity
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryFile
import com.mine.mio.core.model.MemoryScope

private const val MAX_NAME_LENGTH = 40

// 记忆文件名规范化：name = 中文主题词或简短英文词（即显示标题）；不合法返回 null（调用方转 Rejected）。
// 禁止路径分隔符、控制字符、非法标点、空白段、点开头；长度 ≤ 40。
internal fun normalizeMemoryName(raw: String): String? {
    val name = raw.trim()
    if (name.isEmpty() || name.length > MAX_NAME_LENGTH) return null
    if (name.any { it.isISOControl() || it == '\\' || it == '/' }) return null
    if (name.startsWith(".") || name != name.trim()) return null
    if (name.any { it in "*?\"<>|" }) return null
    return name
}

// 实体 ↔ 领域模型映射（桶内私有 internal）。
internal fun MemoryFileEntity.toDomain(): MemoryFile {
    val parsed = MemoryFrontmatter.parse(content)
    return MemoryFile(
        category = runCatching { MemoryCategory.valueOf(category) }.getOrDefault(MemoryCategory.COMPREHENSIVE),
        name = name,
        content = content,
        description = parsed.values[MemoryFrontmatter.KEY_DESCRIPTION].orEmpty(),
        aliases = MemoryFrontmatter.parseAliases(parsed.values[MemoryFrontmatter.KEY_ALIASES].orEmpty()),
        body = parsed.body,
        updatedAt = updatedAt,
        pinned = pinned,
        sortOrder = sortOrder,
    )
}

internal fun MemoryCategory.toColumn(): String = name

// scope → 表列（GLOBAL 的 id 归一空串，免 null 语义）。
internal fun MemoryScope.toColumns(): Pair<String, String> = type.name to id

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
