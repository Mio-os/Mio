package com.mine.minechat.core.memory.store

import com.mine.minechat.core.memory.entity.MemoryFileEntity
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemoryScope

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
