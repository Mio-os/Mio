package com.mine.minechat.core.repository

import com.mine.minechat.core.database.entity.AssistantEntity
import com.mine.minechat.core.database.entity.MessageEntity
import com.mine.minechat.core.database.entity.McpServerEntity
import com.mine.minechat.core.database.entity.ProviderEntity
import com.mine.minechat.core.database.entity.SessionEntity
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.GenerationStats
import com.mine.minechat.core.model.McpServer
import com.mine.minechat.core.model.McpTransport
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.model.defaultThinking
import com.mine.minechat.core.model.log.MineLog
import kotlinx.serialization.json.Json

/*
 * 实体（data/local/entity）↔ 领域模型（domain/model）映射。
 *
 * 约定：
 *  - 枚举字段域模型是枚举、实体存 `.name` 字符串（骨架期零 TypeConverter），此处做互转，解析失败回退默认值。
 *  - 时间戳 / 排序（sort_order/created_at/updated_at）属存储侧，不由映射负责；由各 RepositoryImpl 在 upsert 时补齐。
 *  - 可空引用（assistant.model_id 等）与领域非空 String 之间用「空串 ↔ null」互转。
 */

// ---- Provider ----

internal fun ProviderEntity.toDomain() = Provider(
    id = id,
    name = name,
    type = runCatching { ProviderType.valueOf(type) }.getOrDefault(ProviderType.OpenAI),
    baseUrls = mapOf(
        ProviderType.OpenAI to baseUrlOpenai,
        ProviderType.Google to baseUrlGoogle,
        ProviderType.Claude to baseUrlClaude,
    ),
    apiKey = apiKey,
    paths = mapOf(
        ProviderType.OpenAI to pathOpenai,
        ProviderType.Google to pathGoogle,
        ProviderType.Claude to pathClaude,
    ),
    enabled = enabled,
)

internal fun Provider.toEntity() = ProviderEntity(
    id = id,
    name = name,
    type = type.name,
    baseUrlOpenai = baseUrls[ProviderType.OpenAI].orEmpty(),
    baseUrlGoogle = baseUrls[ProviderType.Google].orEmpty(),
    baseUrlClaude = baseUrls[ProviderType.Claude].orEmpty(),
    apiKey = apiKey,
    pathOpenai = paths[ProviderType.OpenAI].orEmpty(),
    pathGoogle = paths[ProviderType.Google].orEmpty(),
    pathClaude = paths[ProviderType.Claude].orEmpty(),
    enabled = enabled,
)

// ---- Model → 已拆出至 MappersModel.kt（2026-09-29，本文件超 300 行硬门）----

// ---- Assistant ----

internal fun Assistant.toEntity(
    sortOrder: Int = 0,
    createdAt: Long = 0L,
    updatedAt: Long = 0L,
) = AssistantEntity(
    id = id,
    name = name,
    avatar = avatar,
    systemPrompt = systemPrompt,
    modelId = modelId.ifBlank { null },
    description = description,
    personality = personality,
    scenario = scenario,
    firstMessage = firstMessage,
    mesExamples = mesExamples,
    nickname = nickname,
    groupOnlyGreetings = groupOnlyGreetings.toJsonArrayString(),
    alternateGreetings = alternateGreetings.toJsonArrayString(),
    mainPromptOverride = mainPromptOverride,
    postHistoryInstructions = postHistoryInstructions,
    creatorNotes = creatorNotes,
    creator = creator,
    characterVersion = characterVersion,
    source = source,
    cardTags = cardTags.toJsonArrayString(),
    background = background,
    useGradientBackground = useGradientBackground,
    backgroundOpacity = backgroundOpacity,
    streamOutput = streamOutput,
    temperature = temperature,
    topP = topP,
    thinkingConfigOpenai = thinking.columnStringFor(ProviderType.OpenAI),
    thinkingConfigGoogle = thinking.columnStringFor(ProviderType.Google),
    thinkingConfigClaude = thinking.columnStringFor(ProviderType.Claude),
    localTools = localTools.joinToString(","),
    enabledMcpTools = enabledMcpTools.joinToString(","),
    knowledgeBaseId = knowledgeBaseId,
    workenvId = workenvId,
    compressModelId = compressModelId,
    compressTriggerPercent = compressTriggerPercent,
    compressKeepPercent = compressKeepPercent,
    compressTargetTokens = compressTargetTokens,
    presetId = presetId.ifBlank { null },
    worldBookEnabled = worldBookEnabled,
    regexEnabled = regexEnabled,
    sortOrder = sortOrder,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

internal fun AssistantEntity.toDomain(
    referencedWorldBookIds: List<String> = emptyList(),
    referencedRegexScriptIds: List<String> = emptyList(),
) = Assistant(
    id = id,
    name = name,
    avatar = avatar,
    systemPrompt = systemPrompt,
    modelId = modelId.orEmpty(),
    description = description,
    personality = personality,
    scenario = scenario,
    firstMessage = firstMessage,
    mesExamples = mesExamples,
    nickname = nickname,
    groupOnlyGreetings = groupOnlyGreetings.fromJsonArrayString(),
    alternateGreetings = alternateGreetings.fromJsonArrayString(),
    mainPromptOverride = mainPromptOverride,
    postHistoryInstructions = postHistoryInstructions,
    creatorNotes = creatorNotes,
    creator = creator,
    characterVersion = characterVersion,
    source = source,
    cardTags = cardTags.fromJsonArrayString(),
    background = background,
    useGradientBackground = useGradientBackground,
    backgroundOpacity = backgroundOpacity,
    streamOutput = streamOutput,
    temperature = temperature,
    topP = topP,
    thinking = buildMap {
        putColumn(ProviderType.OpenAI, thinkingConfigOpenai)
        putColumn(ProviderType.Google, thinkingConfigGoogle)
        putColumn(ProviderType.Claude, thinkingConfigClaude)
    },
    localTools = localTools.splitToList(),
    enabledMcpTools = enabledMcpTools.splitToList(),
    knowledgeBaseId = knowledgeBaseId,
    workenvId = workenvId,
    compressModelId = compressModelId,
    compressTriggerPercent = compressTriggerPercent,
    compressKeepPercent = compressKeepPercent,
    compressTargetTokens = compressTargetTokens,
    presetId = presetId.orEmpty(),
    worldBookEnabled = worldBookEnabled,
    regexEnabled = regexEnabled,
    referencedWorldBookIds = referencedWorldBookIds,
    referencedRegexScriptIds = referencedRegexScriptIds,
)

/** 字符串列表 → JSON 数组字符串（角色卡列表字段存列用；含特殊字符安全，区别于逗号拼接）。 */
internal fun List<String>.toJsonArrayString(): String =
    kotlinx.serialization.json.JsonArray(map { kotlinx.serialization.json.JsonPrimitive(it) }).toString()

/**
 * 某协议的思考配置 → 存列 JSON 字符串。
 * **等于该协议默认就存空串**（跟随默认演进而非冻结旧默认；先例 = `Provider.baseUrls` 的「缺省空串」口径）。
 * ⚠ 基准是**该协议默认**（[ProviderType.defaultThinking]），不是 `ThinkingConfig()`——
 * 后者是 OpenAI 口径，拿它当基准会把 Gemini/Claude 的默认误判成「已自定义」而写库。
 */
internal fun Map<ProviderType, ThinkingConfig>.columnStringFor(type: ProviderType): String {
    val cfg = this[type] ?: return ""
    return if (cfg == type.defaultThinking()) "" else Json.encodeToString(ThinkingConfig.serializer(), cfg)
}

/** 存列 JSON 字符串 → 该协议的思考配置（空串 / 解析失败 = 不落键，读取侧回退该协议默认）。 */
internal fun MutableMap<ProviderType, ThinkingConfig>.putColumn(type: ProviderType, raw: String) {
    if (raw.isBlank()) return
    runCatching { Json.decodeFromString(ThinkingConfig.serializer(), raw) }.getOrNull()?.let { put(type, it) }
}

/** JSON 数组字符串 → 字符串列表（解析失败回退空表，老数据默认 '[]'）。 */
internal fun String.fromJsonArrayString(): List<String> =
    runCatching {
        val array = kotlinx.serialization.json.Json.parseToJsonElement(this) as? kotlinx.serialization.json.JsonArray
            ?: return emptyList()
        array.mapNotNull { el ->
            val p = el as? kotlinx.serialization.json.JsonPrimitive ?: return@mapNotNull null
            if (p.isString) p.content else null
        }
    }.getOrDefault(emptyList())

// ---- Session ----

internal fun ChatSession.toEntity(
    createdAt: Long = 0L,
    updatedAt: Long = 0L,
) = SessionEntity(
    id = id,
    assistantId = assistantId,
    title = title,
    modelId = modelId,
    createdAt = createdAt,
    updatedAt = updatedAt,
    pinned = pinned,
)

internal fun SessionEntity.toDomain() = ChatSession(
    id = id,
    title = title,
    assistantId = assistantId,
    modelId = modelId,
    createdAt = createdAt,
    updatedAt = updatedAt,
    pinned = pinned,
)

// ---- Message ----

internal fun MessageEntity.toDomain(parts: List<ChatMessagePart> = emptyList()) = ChatMessage(
    id = id,
    role = roleColumnToChatRole(role, id),
    parts = if (parts.isNotEmpty()) parts
    else buildList { if (content.isNotBlank()) add(ChatMessagePart.Text(content)) },
    parentId = parentId,
    swipeGroupId = swipeGroupId,
    versionIndex = versionIndex,
    isSelected = isSelected,
    modelId = modelId,
    createdAt = createdAt,
    finishedAt = finishedAt,
    usage = if (promptTokens == null && completionTokens == null && cachedTokens == null) null
    else TokenUsage(
        promptTokens = promptTokens ?: 0,
        cachedTokens = cachedTokens ?: 0,
        completionTokens = completionTokens ?: 0,
    ),
    stats = if (statsRequestCount == null && statsModelTimeMs == null) null
    else GenerationStats(
        statsRequestCount ?: 0, statsModelTimeMs ?: 0L,
        statsToolTimeMs ?: 0L, statsTtftSumMs ?: 0L, statsTtftCount ?: 0,
    ),
)

/**
 * `message.role` 存列字符串 → [ChatRole]：正常取值就是枚举名。
 * 不认识的列值（旧版 APK 回读新版数据、或脏数据）回落 [ChatRole.Assistant]，好让整条时间线仍读得出来；
 * 但**不再静默** —— 记一行 W 才能查「角色看着不对」的来源（对外行为不变：回落目标仍是 Assistant）。
 */
private fun roleColumnToChatRole(column: String, messageId: String): ChatRole =
    runCatching { ChatRole.valueOf(column) }.getOrElse {
        MineLog.w("ChatRole", "未知 role='$column'（message.id=$messageId）已回落 Assistant，行仍在库")
        ChatRole.Assistant
    }

// ---- McpServer ----

internal fun McpServer.toEntity(
    sortOrder: Int = 0,
    createdAt: Long = 0L,
    updatedAt: Long = 0L,
) = McpServerEntity(
    id = id,
    name = name,
    transport = transport.name,
    url = url,
    command = command,
    args = args.joinToString(","),
    headersJson = headersJson,
    enabled = enabled,
    sortOrder = sortOrder,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

internal fun McpServerEntity.toDomain() = McpServer(
    id = id,
    name = name,
    transport = runCatching { McpTransport.valueOf(transport) }.getOrDefault(McpTransport.SSE),
    url = url,
    command = command,
    args = args.splitToList(),
    headersJson = headersJson,
    enabled = enabled,
)

/** 逗号分隔字符串 → List（同 ModelInfo 的 modalities/abilities 套路；空串 → 空表）。 */
private fun String.splitToList(): List<String> =
    if (isBlank()) emptyList() else split(",").map { it.trim() }.filter { it.isNotEmpty() }