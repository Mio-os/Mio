package com.mine.minechat.core.subagent

import com.mine.minechat.core.model.SubagentMessage
import com.mine.minechat.core.model.SubagentSession
import com.mine.minechat.core.model.SubagentStatus
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.subagent.entity.SubagentMessageEntity
import com.mine.minechat.core.subagent.entity.SubagentSessionEntity

/** 实体 ↔ 域模型映射（桶内私有 internal，对齐 memory/knowledge Mappers 套路）。 */
internal fun SubagentSessionEntity.toDomain(): SubagentSession = SubagentSession(
    id = id,
    parentSessionId = parentSessionId,
    parentSubagentId = parentSubagentId,
    depth = depth,
    task = task,
    description = description,
    status = runCatching { SubagentStatus.valueOf(status) }.getOrDefault(SubagentStatus.INTERRUPTED),
    modelId = modelId,
    providerId = providerId,
    createdAt = createdAt,
    finishedAt = finishedAt,
    error = error,
    finalText = finalText,
    usage = if (usagePromptTokens != null || usageCompletionTokens != null) {
        TokenUsage(promptTokens = usagePromptTokens ?: 0, completionTokens = usageCompletionTokens ?: 0)
    } else null,
)

internal fun SubagentSession.toEntity(): SubagentSessionEntity = SubagentSessionEntity(
    id = id,
    parentSessionId = parentSessionId,
    parentSubagentId = parentSubagentId,
    depth = depth,
    task = task,
    description = description,
    status = status.name,
    modelId = modelId,
    providerId = providerId,
    createdAt = createdAt,
    finishedAt = finishedAt,
    error = error,
    finalText = finalText,
    usagePromptTokens = usage?.promptTokens,
    usageCompletionTokens = usage?.completionTokens,
)

internal fun SubagentMessageEntity.toDomain(): SubagentMessage = SubagentMessage(
    id = id,
    subagentId = subagentId,
    seq = seq,
    role = role,
    text = text,
    reasoning = reasoning,
    toolCallsJson = toolCallsJson,
    toolCallId = toolCallId,
    toolName = toolName,
    createdAt = createdAt,
)

internal fun SubagentMessage.toEntity(): SubagentMessageEntity = SubagentMessageEntity(
    id = id,
    subagentId = subagentId,
    seq = seq,
    role = role,
    text = text,
    reasoning = reasoning,
    toolCallsJson = toolCallsJson,
    toolCallId = toolCallId,
    toolName = toolName,
    createdAt = createdAt,
)
