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

// 实体 ↔ 领域模型映射：枚举存 .name 字符串（解析失败回退默认），可空引用用「空串 ↔ null」互转
// 时间戳/排序由各 RepositoryImpl 在 upsert 时补齐，不由映射负责

// ---- Provider ----

internal fun ProviderEntity.toDomain(cipher: ApiKeyCipher) = Provider(
    id = id,
    name = name,
    type = runCatching { ProviderType.valueOf(type) }.getOrDefault(ProviderType.OpenAI),
    baseUrl = baseUrl,
    apiKey = cipher.decrypt(apiKey),
    path = path,
    enabled = enabled,
    // 旧行/坏值一律回落 MODEL：语音行由语音仓库显式写 VOICE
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

// 实体 → 助手领域对象；config = 助手级配置行投影（缺行走出厂值），引用 id 列表取自连接表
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
    // null = 旧行 / 用户输入：回落 user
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

// message.role 存列字符串 → ChatRole；未知值记 W 后回落 Assistant（时间线仍可读）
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