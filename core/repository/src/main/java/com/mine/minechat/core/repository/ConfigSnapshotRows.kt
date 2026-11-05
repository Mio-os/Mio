package com.mine.minechat.core.repository

import com.mine.minechat.core.database.entity.ConfigSnapshotEntity
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ConfigScope
import com.mine.minechat.core.model.SessionConfig

// 配置层表行 ↔ 领域快照的唯一编解码通道，三层（GLOBAL/ASSISTANT/SESSION）共用同一份 payload schema
internal fun SessionConfig.toConfigRow(
    scope: ConfigScope,
    ownerId: String,
    updatedAt: Long = System.currentTimeMillis(),
): ConfigSnapshotEntity = ConfigSnapshotEntity(
    id = "${scope.name}:$ownerId",
    scope = scope.name,
    ownerId = ownerId,
    payload = toColumnString(),
    updatedAt = updatedAt,
)

// 存行 → 领域快照；坏 JSON / 空 payload = null（未落库态哨兵）
internal fun ConfigSnapshotEntity.toSessionConfig(): SessionConfig? = payload.configFromColumn(ownerId)

// 助手 → 助手级配置 payload；两个引用 id 列表刻意留空（真相在连接表，读助手时回填）
internal fun Assistant.toConfigPayload(): SessionConfig = SessionConfig(
    promptMode = promptMode,
    temperature = temperature,
    topP = topP,
    localTools = localTools,
    enabledMcpTools = enabledMcpTools,
    presetId = presetId,
    worldBookEnabled = worldBookEnabled,
    referencedWorldBookIds = emptyList(),
    regexEnabled = regexEnabled,
    referencedRegexScriptIds = emptyList(),
    compressModelId = compressModelId,
    compressTriggerPercent = compressTriggerPercent,
    compressKeepPercent = compressKeepPercent,
    compressRatio = compressRatio,
    knowledgeBaseId = knowledgeBaseId,
    workenvId = workenvId,
    imageModelId = imageModelId,
    runMode = runMode,
    flowId = flowId,
)
