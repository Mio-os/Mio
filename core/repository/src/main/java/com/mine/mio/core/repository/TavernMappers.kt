package com.mine.mio.core.repository

import com.mine.mio.core.database.entity.PresetEntity
import com.mine.mio.core.database.entity.PresetEntryEntity
import com.mine.mio.core.database.entity.RegexGroupEntity
import com.mine.mio.core.database.entity.RegexScriptEntity
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.core.model.RegexGroup
import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.RegexScope
import com.mine.mio.core.model.RegexScript
import com.mine.mio.core.model.TavernPreset
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

// 预设与纯显示正则实体 ↔ 领域模型映射

internal fun TavernPreset.toEntity(createdAt: Long = 0L, updatedAt: Long = 0L) = PresetEntity(
    id = id,
    name = name,
    squashSystemMessages = squashSystemMessages,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

internal fun PresetEntity.toDomain(entries: List<PresetEntry> = emptyList()) = TavernPreset(
    id = id,
    name = name,
    squashSystemMessages = squashSystemMessages,
    entries = entries,
)

internal fun PresetEntry.toEntity(presetId: String) = PresetEntryEntity(
    presetId = presetId,
    entryIndex = entryIndex,
    identifier = identifier,
    name = name,
    enabled = enabled,
    role = role,
    content = content,
    injectionPosition = injectionPosition,
    injectionDepth = injectionDepth,
    injectionOrder = injectionOrder,
    systemPrompt = systemPrompt,
    marker = marker,
    forbidOverrides = forbidOverrides,
    mounted = mounted,
)

internal fun PresetEntryEntity.toDomain() = PresetEntry(
    entryIndex = entryIndex,
    identifier = identifier,
    name = name,
    enabled = enabled,
    role = role,
    content = content,
    injectionPosition = injectionPosition,
    injectionDepth = injectionDepth,
    injectionOrder = injectionOrder,
    systemPrompt = systemPrompt,
    marker = marker,
    forbidOverrides = forbidOverrides,
    mounted = mounted,
)

// ---- RegexScript ----

internal fun RegexGroupEntity.toDomain(scriptCount: Int = 0) = RegexGroup(
    id = id,
    name = name,
    scriptCount = scriptCount,
    ownerAssistantId = ownerAssistantId,
)

internal fun RegexScript.toEntity(createdAt: Long = 0L, updatedAt: Long = 0L) = RegexScriptEntity(
    id = id,
    name = name,
    groupId = groupId,
    sortOrder = sortOrder,
    findRegex = findRegex,
    replaceString = replaceString,
    trimStringsJson = trimStrings.toJsonArrayString(),
    placementJson = placement.map { it.code }.toIntJsonArrayString(),
    disabled = disabled,
    minDepth = minDepth,
    maxDepth = maxDepth,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

internal fun RegexScriptEntity.toDomain(ownerAssistantId: String? = null) = RegexScript(
    id = id,
    name = name,
    ownerAssistantId = ownerAssistantId,
    groupId = groupId,
    sortOrder = sortOrder,
    scope = if (ownerAssistantId != null) RegexScope.SCOPED else RegexScope.GLOBAL,
    findRegex = findRegex,
    replaceString = replaceString,
    trimStrings = trimStringsJson.fromJsonArrayString(),
    placement = placementJson.fromIntJsonArrayString().mapNotNull { RegexPlacement.fromCode(it) },
    disabled = disabled,
    minDepth = minDepth,
    maxDepth = maxDepth,
)

private fun List<Int>.toIntJsonArrayString(): String =
    JsonArray(map { JsonPrimitive(it) }).toString()

private fun String.fromIntJsonArrayString(): List<Int> =
    runCatching {
        val array = Json.parseToJsonElement(this) as? JsonArray ?: return emptyList()
        array.mapNotNull { el -> (el as? JsonPrimitive)?.content?.toIntOrNull() }
    }.getOrDefault(emptyList())
