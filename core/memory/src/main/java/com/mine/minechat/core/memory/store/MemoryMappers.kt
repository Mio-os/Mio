package com.mine.minechat.core.memory.store

import com.mine.minechat.core.memory.entity.MemoryFileEntity
import com.mine.minechat.core.memory.entity.MemorySceneEntity
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemorySceneCard
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryScopeType

/** 实体 ↔ 领域模型映射（桶内私有 internal，同 core:knowledge Mappers 套路）。 */
internal fun MemoryFileEntity.toDomain(): MemoryFile {
    val parsed = MemoryFrontmatter.parse(content)
    val name = path.substringAfterLast('/').removeSuffix(".md")
    return MemoryFile(
        path = path,
        content = content,
        title = parsed.values[MemoryFrontmatter.KEY_TITLE]?.takeIf { it.isNotBlank() }
            ?: memoryTitleOfName(name),
        description = parsed.values[MemoryFrontmatter.KEY_DESCRIPTION].orEmpty(),
        aliases = MemoryFrontmatter.parseAliases(parsed.values[MemoryFrontmatter.KEY_ALIASES].orEmpty()),
        body = parsed.body,
        updatedAt = updatedAt,
    )
}

internal fun MemorySceneEntity.toDomain(): MemorySceneCard =
    MemorySceneCard(sessionId = sessionId, anchorMessageId = anchorMessageId, content = content, createdAt = createdAt)

/** scope → 表列（GLOBAL 的 id 归一空串，免 null 语义）。 */
internal fun MemoryScope.toColumns(): Pair<String, String> = type.name to id

/** 从虚拟路径提文件名（food for /topics/food.md）。 */
internal fun memoryNameOf(path: String): String = path.substringAfterLast('/').removeSuffix(".md")

/** SESSION 域的文件库写操作一律拒（现场态走状态卡，方案 D1）。 */
internal val MemoryScopeType.usesFileStore: Boolean get() = this != MemoryScopeType.SESSION
