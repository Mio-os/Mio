package com.mine.minechat.core.memory.store

import com.mine.minechat.core.memory.entity.MemoryFileEntity
import com.mine.minechat.core.memory.entity.MemoryRunEntity
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.memory.dao.MemoryProgressDao
import com.mine.minechat.core.memory.entity.MemoryProgressEntity
import com.mine.minechat.core.model.MemoryScopeType
import com.mine.minechat.core.model.TokenUsage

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

// 历史行 ↔ run（文件名列换行分隔）。
internal fun MemoryRunEntity.toDomain(): MemoryConsolidationRun = MemoryConsolidationRun(
    scope = MemoryScope(
        type = runCatching { MemoryScopeType.valueOf(scopeType) }.getOrDefault(MemoryScopeType.GLOBAL),
        id = scopeId,
    ),
    finishedAt = finishedAt,
    fullReview = fullReview,
    changedFiles = changedFiles.lines().filter { it.isNotBlank() },
    deletedFiles = deletedFiles.lines().filter { it.isNotBlank() },
    error = error,
    durationMs = durationMs,
    usage = if (usagePromptTokens != null || usageCompletionTokens != null) {
        TokenUsage(promptTokens = usagePromptTokens ?: 0, completionTokens = usageCompletionTokens ?: 0)
    } else null,
)

internal fun MemoryConsolidationRun.toEntity(): MemoryRunEntity = MemoryRunEntity(
    scopeType = scope.type.name,
    scopeId = scope.id,
    finishedAt = finishedAt,
    fullReview = fullReview,
    changedFiles = changedFiles.joinToString("\n"),
    deletedFiles = deletedFiles.joinToString("\n"),
    error = error,
    durationMs = durationMs,
    usagePromptTokens = usage?.promptTokens,
    usageCompletionTokens = usage?.completionTokens,
)

// scope → 表列（GLOBAL 的 id 归一空串，免 null 语义）。
internal fun MemoryScope.toColumns(): Pair<String, String> = type.name to id

// 整理进度写入（consolidate/ 沉淀器专用口，不经 domain 接口）。
internal suspend fun recordProgress(
    progressDao: MemoryProgressDao,
    scope: MemoryScope,
    messageIds: List<String>,
    at: Long = System.currentTimeMillis(),
) {
    if (messageIds.isEmpty()) return
    val (type, id) = scope.toColumns()
    progressDao.insertAll(messageIds.map { MemoryProgressEntity(type, id, it, at) })
}
