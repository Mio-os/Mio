package com.mine.minechat.core.repository

import com.mine.minechat.core.database.entity.AutomationTaskEntity
import com.mine.minechat.core.model.AutomationTask

internal fun AutomationTask.toEntity(json: kotlinx.serialization.json.Json, stored: AutomationTaskEntity? = null) = AutomationTaskEntity(
    id = id,
    title = title,
    kind = kind.name,
    enabled = enabled,
    triggersJson = TaskSettings(triggers, action, position, returnResult).encode(json),
    anchorType = anchorType,
    anchorId = anchorId,
    execution = execution.name,
    configBaseScope = stored?.configBaseScope ?: "GLOBAL",
    configBaseOwnerId = stored?.configBaseOwnerId.orEmpty(),
    recurring = recurring,
    maxRuns = maxRuns,
    createdAt = createdAt,
    updatedAt = updatedAt,
    nextFireAt = nextFireAt,
    lastRunAt = lastRunAt,
    runCount = runCount,
    consecutiveMisses = consecutiveMisses,
)
