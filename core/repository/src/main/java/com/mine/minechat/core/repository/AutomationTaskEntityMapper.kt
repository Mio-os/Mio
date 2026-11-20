package com.mine.minechat.core.repository

import com.mine.minechat.core.database.entity.AutomationTaskEntity
import com.mine.minechat.core.model.AutomationTask

import com.mine.minechat.core.model.AgentConfigOverrides
import com.mine.minechat.core.model.AgentConfigBaseline
import com.mine.minechat.core.domain.session.AgentConfigResolver
import com.mine.minechat.core.model.AutomationKind
import com.mine.minechat.core.model.AutomationAction
import com.mine.minechat.core.model.ExecutionKind
import kotlinx.serialization.json.Json

internal fun AutomationTask.toEntity(json: kotlinx.serialization.json.Json, stored: AutomationTaskEntity? = null) = AutomationTaskEntity(
    id = id,
    title = title,
    kind = kind.name,
    enabled = enabled,
    triggersJson = (recipe?.let { TaskSettings(triggers, recipe = it, version = 2) }
        ?: TaskSettings(triggers, action, position, returnResult)).encode(json),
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

internal fun AutomationTaskEntity.toDomain(
    json: Json,
    base: AgentConfigBaseline?,
    overrides: AgentConfigOverrides,
    validPreset: Boolean,
): AutomationTask {
    val settings = TaskSettings.decode(json, id, triggersJson)
    val defaults = base ?: AgentConfigResolver.builtin
    val useOrganizer = settings.action == AutomationAction.MEMORY_CONSOLIDATE &&
        execution == ExecutionKind.CHILD.name && !settings.returnResult
    val effectiveBase = if (useOrganizer) defaults.copy(values = defaults.values.copy(
        presetId = com.mine.minechat.core.model.MEMORY_PRESET_ID,
        localTools = listOf(com.mine.minechat.core.domain.tool.MEMORY_TOOL_ID),
    )) else defaults
    val resolved = AgentConfigResolver.automation(effectiveBase, id, overrides)
    val config = resolved.values
    return AutomationTask(
    id = id,
    title = title,
    kind = AutomationKind.valueOf(kind),
    enabled = enabled,
    triggers = settings.triggers,
    anchorType = anchorType,
    anchorId = anchorId,
    execution = ExecutionKind.valueOf(execution),
    modelId = config.chatModelId,
    presetId = config.presetId,
    toolGroups = config.localTools,
    recurring = recurring,
    maxRuns = maxRuns,
    createdAt = createdAt,
    updatedAt = updatedAt,
    nextFireAt = nextFireAt,
    lastRunAt = lastRunAt,
    runCount = runCount,
    consecutiveMisses = consecutiveMisses,
    action = settings.action.takeIf { it.usesSchedule || kind == AutomationKind.SYSTEM.name } ?: AutomationAction.PROMPT,
    position = settings.position,
    returnResult = settings.returnResult,
    presetBindingRequired = overrides.presetId() != null && !validPreset,
    bindingOverrides = overrides,
    resolvedConfig = resolved,
    scopeAvailable = base != null,
    recipe = settings.recipe,
    )
}
