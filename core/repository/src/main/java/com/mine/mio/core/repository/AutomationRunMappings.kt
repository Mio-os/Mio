package com.mine.mio.core.repository

import com.mine.mio.core.database.entity.AutomationRunEntity
import com.mine.mio.core.model.AutomationRun
import com.mine.mio.core.model.AutomationRunStatus

internal fun AutomationRunEntity.toDomain() = AutomationRun(
    id = id,
    taskId = taskId,
    sessionId = sessionId,
    startedAt = startedAt,
    finishedAt = finishedAt,
    status = AutomationRunStatus.valueOf(status),
    error = error,
    durationMs = durationMs,
    usagePromptTokens = usagePromptTokens,
    usageCompletionTokens = usageCompletionTokens,
    kernelRunId = kernelRunId, triggerKey = triggerKey, logicalTarget = logicalTarget,
    sourceSessionId = sourceSessionId, sourceReplyId = sourceReplyId, ruleVersion = ruleVersion,
    inputIds = kotlinx.serialization.json.Json.decodeFromString(inputIds), configSnapshot = configSnapshot,
)

internal fun AutomationRun.toEntity() = AutomationRunEntity(
    id = id,
    taskId = taskId,
    sessionId = sessionId,
    startedAt = startedAt,
    finishedAt = finishedAt,
    status = status.name,
    error = error,
    durationMs = durationMs,
    usagePromptTokens = usagePromptTokens,
    usageCompletionTokens = usageCompletionTokens,
    kernelRunId = kernelRunId, triggerKey = triggerKey, logicalTarget = logicalTarget,
    sourceSessionId = sourceSessionId, sourceReplyId = sourceReplyId, ruleVersion = ruleVersion,
    inputIds = kotlinx.serialization.json.Json.encodeToString(inputIds), configSnapshot = configSnapshot,
)
