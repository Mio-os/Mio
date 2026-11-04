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
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.GenerationStats
import com.mine.minechat.core.model.McpServer
import com.mine.minechat.core.model.McpTransport
import com.mine.minechat.core.model.MessageSource
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderKind
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.SessionType
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.repository.security.ApiKeyCipher

/*
 * 实体（data/local/entity）↔ 领域模型（domain/model）映射。
 *
 * 约定：
 *  - 枚举字段域模型是枚举、实体存 `.name` 字符串（骨架期零 TypeConverter），此处做互转，解析失败回退默认值。
 *  - 时间戳 / 排序（sort_order/created_at/updated_at）属存储侧，不由映射负责；由各 RepositoryImpl 在 upsert 时补齐。
 *  - 可空引用（assistant.model_id 等）与领域非空 String 之间用「空串 ↔ null」互转。
 */

// ---- Provider ----

internal fun ProviderEntity.toDomain(cipher: ApiKeyCipher) = Provider(
    id = id,
    name = name,
    type = runCatching { ProviderType.valueOf(type) }.getOrDefault(ProviderType.OpenAI),
    baseUrl = baseUrl,
    apiKey = cipher.decrypt(apiKey),
    path = path,
    enabled = enabled,
    // 旧行（v47 之前）/坏值一律回落 MODEL：语音行由语音仓库显式写 VOICE，不做猜测
    kind = runCatching { ProviderKind.valueOf(kind) }.getOrDefault(ProviderKind.MODEL),
)

internal fun Provider.toEntity(cipher: ApiKeyCipher) = ProviderEntity(
    id = id,
    name = name,
    type = type.name,
    baseUrl = baseUrl,
    apiKey = cipher.encrypt(apiKey),
    path = path,
    enabled = enabled,
    kind = kind.name,
)

// ---- Model → 已拆出至 MappersModel.kt----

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
    sortOrder = sortOrder,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

/**
 * 实体 → 助手领域对象。[config] = `config_snapshot(scope = ASSISTANT)` 那一行的投影
 * （v42：18 个配置键迁出本表；缺行/坏 JSON ⇒ 走 `SessionConfig` 出厂值）。
 * [referencedWorldBookIds] / [referencedRegexScriptIds] 仍取自连接表（不进 payload，单一真相在连接表）。
 */
internal fun AssistantEntity.toDomain(
    config: SessionConfig? = null,
    referencedWorldBookIds: List<String> = emptyList(),
    referencedRegexScriptIds: List<String> = emptyList(),
): Assistant {
    val c = config ?: SessionConfig()
    return Assistant(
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
        temperature = c.temperature,
        topP = c.topP,
        localTools = c.localTools,
        enabledMcpTools = c.enabledMcpTools,
        knowledgeBaseId = c.knowledgeBaseId,
        workenvId = c.workenvId,
        imageModelId = c.imageModelId,
        compressModelId = c.compressModelId,
        compressTriggerPercent = c.compressTriggerPercent,
        compressKeepPercent = c.compressKeepPercent,
        compressRatio = c.compressRatio,
        promptMode = c.promptMode,
        presetId = c.presetId,
        worldBookEnabled = c.worldBookEnabled,
        regexEnabled = c.regexEnabled,
        runMode = c.runMode,
        flowId = c.flowId,
        referencedWorldBookIds = referencedWorldBookIds,
        referencedRegexScriptIds = referencedRegexScriptIds,
    )
}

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
    parentSessionId = parentSessionId,
    originMessageId = originMessageId,
    sessionType = sessionType.name,
    depth = depth,
)

internal fun SessionEntity.toDomain(config: SessionConfig? = null) = ChatSession(
    id = id,
    title = title,
    assistantId = assistantId,
    modelId = modelId,
    createdAt = createdAt,
    updatedAt = updatedAt,
    pinned = pinned,
    parentSessionId = parentSessionId,
    originMessageId = originMessageId,
    config = config,
    sessionType = runCatching { SessionType.valueOf(sessionType) }.getOrDefault(SessionType.MAIN),
    depth = depth.coerceAtLeast(0),
)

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
    // null = 旧行 / 用户输入：回落 user——历史行语义不变（v48 之前的库没有 source 列）
    source = source ?: MessageSource.USER,
    createdAt = createdAt,
    finishedAt = finishedAt,
    usage = if (promptTokens == null && completionTokens == null && cachedTokens == null) null
    else TokenUsage(
        promptTokens = promptTokens ?: 0,
        cachedTokens = cachedTokens ?: 0,
        completionTokens = completionTokens ?: 0,
    ),
    lastUsage = if (lastPromptTokens == null && lastCompletionTokens == null && lastCachedTokens == null) null
    else TokenUsage(
        promptTokens = lastPromptTokens ?: 0,
        cachedTokens = lastCachedTokens ?: 0,
        completionTokens = lastCompletionTokens ?: 0,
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
    args = args.toJsonArrayString(), // JSON 数组：参数可含逗号（旧逗号拼接会把 `--filter=a,b` 拆错）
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
    args = args.parseArgsColumn(), // 宽容读：JSON 数组优先，旧逗号格式回退
    headersJson = headersJson,
    enabled = enabled,
)