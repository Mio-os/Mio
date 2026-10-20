package com.mine.minechat.core.memory.store

import com.mine.minechat.core.memory.entity.MemoryFileEntity
import com.mine.minechat.core.memory.entity.MemoryRunEntity
import com.mine.minechat.core.memory.entity.MemorySceneEntity
import com.mine.minechat.core.model.MemoryConsolidationRun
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

/** 历史行 ↔ run（路径列换行分隔，路径规范不含换行）。 */
internal fun MemoryRunEntity.toDomain(): MemoryConsolidationRun = MemoryConsolidationRun(
    scope = MemoryScope(
        type = runCatching { MemoryScopeType.valueOf(scopeType) }.getOrDefault(MemoryScopeType.GLOBAL),
        id = scopeId,
    ),
    finishedAt = finishedAt,
    fullReview = fullReview,
    changedPaths = changedPaths.lines().filter { it.isNotBlank() },
    deletedPaths = deletedPaths.lines().filter { it.isNotBlank() },
    error = error,
    durationMs = durationMs,
)

internal fun MemoryConsolidationRun.toEntity(): MemoryRunEntity = MemoryRunEntity(
    scopeType = scope.type.name,
    scopeId = scope.id,
    finishedAt = finishedAt,
    fullReview = fullReview,
    changedPaths = changedPaths.joinToString("\n"),
    deletedPaths = deletedPaths.joinToString("\n"),
    error = error,
    durationMs = durationMs,
)

/** scope → 表列（GLOBAL 的 id 归一空串，免 null 语义）。 */
internal fun MemoryScope.toColumns(): Pair<String, String> = type.name to id

/** 从虚拟路径提文件名（food for /topics/food.md）。 */
internal fun memoryNameOf(path: String): String = path.substringAfterLast('/').removeSuffix(".md")
