package com.mine.minechat.core.repository

import com.mine.minechat.core.database.entity.PresetEntity
import com.mine.minechat.core.database.entity.PresetEntryEntity
import com.mine.minechat.core.database.entity.RegexGroupEntity
import com.mine.minechat.core.database.entity.RegexScriptEntity
import com.mine.minechat.core.database.entity.WorldBookEntity
import com.mine.minechat.core.database.entity.WorldBookEntryEntity
import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.PresetModelParams
import com.mine.minechat.core.model.RegexGroup
import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScope
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.core.model.WorldBookEntry
import com.mine.minechat.core.model.WorldInfoPosition
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/*
 * ST 组装管线实体 ↔ 领域模型映射（见 design/功能/ST组装管线/方案.md §3）。
 *
 * 约定（同 Mappers.kt）：
 *  - 枚举字段域模型是枚举、实体存 `.name`（scope）或整数 code（position/placement），此处互转，解析失败回退默认。
 *  - 值对象（modelParams / keys / placement / trimStrings / injectionTrigger）存 JSON 字符串列，一次性读写。
 *  - 时间戳属存储侧，由各 RepositoryImpl 在 upsert 时补齐，不由映射负责。
 *  - 字符串数组复用 Mappers.kt 的 toJsonArrayString / fromJsonArrayString（同模块 internal）。
 */

private val paramsJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = false
    explicitNulls = false
}

// ---- Preset ----

internal fun TavernPreset.toEntity(createdAt: Long = 0L, updatedAt: Long = 0L) = PresetEntity(
    id = id,
    name = name,
    isDefault = isDefault,
    modelParamsJson = paramsJson.encodeToString(PresetModelParams.serializer(), modelParams),
    createdAt = createdAt,
    updatedAt = updatedAt,
)

/** [entries] 由调用方（RepositoryImpl）从明细表读出后回填；列表流不携带明细时传空表。 */
internal fun PresetEntity.toDomain(entries: List<PresetEntry> = emptyList()) = TavernPreset(
    id = id,
    name = name,
    isDefault = isDefault,
    modelParams = runCatching { paramsJson.decodeFromString(PresetModelParams.serializer(), modelParamsJson) }
        .getOrDefault(PresetModelParams()),
    entries = entries,
)

internal fun PresetEntry.toEntity(presetId: String) = PresetEntryEntity(
    presetId = presetId,
    entryIndex = entryIndex,
    id = id,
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
    injectionTriggerJson = injectionTrigger.toJsonArrayString(),
    mounted = mounted,
)

internal fun PresetEntryEntity.toDomain() = PresetEntry(
    entryIndex = entryIndex,
    id = id,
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
    injectionTrigger = injectionTriggerJson.fromJsonArrayString(),
    mounted = mounted,
)

// ---- WorldBook ----

internal fun WorldBook.toEntity(createdAt: Long = 0L, updatedAt: Long = 0L) = WorldBookEntity(
    id = id,
    name = name,
    ownerAssistantId = ownerAssistantId,
    enabled = enabled,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

/** [entries] 由调用方从明细表读出后回填。 */
internal fun WorldBookEntity.toDomain(entries: List<WorldBookEntry> = emptyList()) = WorldBook(
    id = id,
    name = name,
    ownerAssistantId = ownerAssistantId,
    enabled = enabled,
    entries = entries,
)

internal fun WorldBookEntry.toEntity(worldBookId: String) = WorldBookEntryEntity(
    worldBookId = worldBookId,
    entryId = entryId,
    title = title,
    keysJson = keys.toJsonArrayString(),
    keysecondaryJson = keysecondary.toJsonArrayString(),
    content = content,
    enabled = enabled,
    constant = constant,
    selective = selective,
    selectiveLogic = selectiveLogic,
    position = position.code,
    depth = depth,
    role = role,
    sortOrder = sortOrder,
    probability = probability,
    useProbability = useProbability,
    caseSensitive = caseSensitive,
    matchWholeWords = matchWholeWords,
)

internal fun WorldBookEntryEntity.toDomain() = WorldBookEntry(
    entryId = entryId,
    title = title,
    keys = keysJson.fromJsonArrayString(),
    keysecondary = keysecondaryJson.fromJsonArrayString(),
    content = content,
    enabled = enabled,
    constant = constant,
    selective = selective,
    selectiveLogic = selectiveLogic,
    position = WorldInfoPosition.fromCode(position),
    depth = depth,
    role = role,
    sortOrder = sortOrder,
    probability = probability,
    useProbability = useProbability,
    caseSensitive = caseSensitive,
    matchWholeWords = matchWholeWords,
)

// ---- RegexScript ----

internal fun RegexGroupEntity.toDomain(scriptCount: Int = 0) = RegexGroup(
    id = id,
    name = name,
    scriptCount = scriptCount,
)

internal fun RegexScript.toEntity(createdAt: Long = 0L, updatedAt: Long = 0L) = RegexScriptEntity(
    id = id,
    name = name,
    ownerAssistantId = ownerAssistantId,
    presetId = presetId,
    groupId = groupId,
    scope = scope.name,
    findRegex = findRegex,
    replaceString = replaceString,
    trimStringsJson = trimStrings.toJsonArrayString(),
    placementJson = placement.map { it.code }.toIntJsonArrayString(),
    disabled = disabled,
    markdownOnly = markdownOnly,
    promptOnly = promptOnly,
    substituteRegex = substituteRegex,
    runOnEdit = runOnEdit,
    minDepth = minDepth,
    maxDepth = maxDepth,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

internal fun RegexScriptEntity.toDomain() = RegexScript(
    id = id,
    name = name,
    ownerAssistantId = ownerAssistantId,
    presetId = presetId,
    groupId = groupId,
    scope = runCatching { RegexScope.valueOf(scope) }.getOrDefault(RegexScope.GLOBAL),
    findRegex = findRegex,
    replaceString = replaceString,
    trimStrings = trimStringsJson.fromJsonArrayString(),
    placement = placementJson.fromIntJsonArrayString().mapNotNull { RegexPlacement.fromCode(it) },
    disabled = disabled,
    markdownOnly = markdownOnly,
    promptOnly = promptOnly,
    substituteRegex = substituteRegex,
    runOnEdit = runOnEdit,
    minDepth = minDepth,
    maxDepth = maxDepth,
)

/** 整数列表 → JSON 数组字符串（placement 存 code 数组，如 [1,2,5]）。 */
private fun List<Int>.toIntJsonArrayString(): String =
    JsonArray(map { JsonPrimitive(it) }).toString()

/** JSON 数组字符串 → 整数列表（解析失败 / 非数字项丢弃，回退空表）。 */
private fun String.fromIntJsonArrayString(): List<Int> =
    runCatching {
        val array = Json.parseToJsonElement(this) as? JsonArray ?: return emptyList()
        array.mapNotNull { el -> (el as? JsonPrimitive)?.content?.toIntOrNull() }
    }.getOrDefault(emptyList())
