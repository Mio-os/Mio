package com.mine.mio.core.repository

import com.mine.mio.core.database.entity.AssistantEntity
import com.mine.mio.core.database.entity.MessageEntity
import com.mine.mio.core.database.entity.McpServerEntity
import com.mine.mio.core.database.entity.ProviderEntity
import com.mine.mio.core.database.entity.SessionEntity
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.McpTransport
import com.mine.mio.core.model.MessageSource
import com.mine.mio.core.model.ReceiptPlacement
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderKind
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.SessionType
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.repository.security.ApiKeyCipher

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
    thinkingPassback = thinkingPassback,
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
    thinkingPassback = thinkingPassback,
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
    description = description,
    personality = personality,
    scenario = scenario,
    firstMessage = firstMessage,
    mesExamples = mesExamples,
    alternateGreetings = alternateGreetings.toJsonArrayString(),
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
): Assistant {
    val c = config ?: SessionConfig()
    return Assistant(
        id = id,
        name = name,
        avatar = avatar,
        modelId = c.chatModelId,
        description = description,
        personality = personality,
        scenario = scenario,
        firstMessage = firstMessage,
        mesExamples = mesExamples,
        alternateGreetings = alternateGreetings.fromJsonArrayString(),
        background = background,
        useGradientBackground = useGradientBackground,
        backgroundOpacity = backgroundOpacity,
        localTools = c.localTools,
        knowledgeBaseId = c.knowledgeBaseId,
        workenvId = c.workenvId,
        imageModelId = c.imageModelId,
        advancedImageProfileId = c.advancedImageProfileId,
        videoProfileId = c.videoProfileId,
        compressModelId = c.compressModelId,
        compressPrecompact = c.compressPrecompact,
        compressTriggerPercent = c.compressTriggerPercent,
        compressKeepPercent = c.compressKeepPercent,
        compressRatio = c.compressRatio,
        presetId = c.presetId,
        worldBookEnabled = c.worldBookEnabled,
        regexEnabled = c.regexEnabled,
        runMode = c.runMode,
        flowId = c.flowId,
        runInterventions = c.runInterventions,
        worldBookGroupIds = c.worldBookGroupIds,
        regexGroupIds = c.regexGroupIds,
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
    workspaceCwd = config?.workspaceCwd ?: "/workspace",
    workspaceBindingId = config?.workspaceBindingId.orEmpty(),
    createdAt = createdAt,
    updatedAt = updatedAt,
    pinned = pinned,
    parentSessionId = parentSessionId,
    originMessageId = originMessageId,
    sessionType = sessionType.name,
    depth = depth,
)

internal fun SessionEntity.toDomain(config: SessionConfig? = null, automated: Boolean = false) = ChatSession(
    id = id,
    title = title,
    assistantId = assistantId,
    modelId = config?.chatModelId?.ifBlank { null },
    createdAt = createdAt,
    updatedAt = updatedAt,
    pinned = pinned,
    parentSessionId = parentSessionId,
    originMessageId = originMessageId,
    config = config?.copy(workspaceCwd = workspaceCwd, workspaceBindingId = workspaceBindingId),
    sessionType = when (sessionType) {
        "AUTO", "MEMORY" -> SessionType.SUBAGENT
        else -> runCatching { SessionType.valueOf(sessionType) }.getOrDefault(SessionType.MAIN)
    },
    depth = depth.coerceAtLeast(0),
    dispatchedByAutomation = automated || sessionType == "AUTO" || sessionType == "MEMORY",
)

internal fun MessageEntity.toDomain(
    parts: List<ChatMessagePart> = emptyList(),
    receiptPlacement: ReceiptPlacement? = null,
    contextBudget: com.mine.mio.core.model.ReplyContextBudget? = null,
) = ChatMessage(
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
    receiptPlacement = receiptPlacement,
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
    stats = if (statsRequestCount == null && statsModelTimeMs == null && contextBudget == null) null
    else GenerationStats(
        statsRequestCount ?: 0, statsModelTimeMs ?: 0L,
        statsToolTimeMs ?: 0L, statsTtftSumMs ?: 0L, statsTtftCount ?: 0, interrupted, contextBudget,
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
    transport = runCatching { McpTransport.valueOf(transport) }.getOrDefault(McpTransport.HTTP),
    url = url,
    command = command,
    args = args.parseArgsColumn(), // 宽容读：JSON 数组优先，旧逗号格式回退
    headersJson = headersJson,
    enabled = enabled,
)
