package com.mine.mio.core.repository

import com.mine.mio.core.database.entity.AssistantEntity
import com.mine.mio.core.database.entity.MessageEntity
import com.mine.mio.core.database.entity.McpServerEntity
import com.mine.mio.core.database.entity.ModelEntity
import com.mine.mio.core.database.entity.ProviderEntity
import com.mine.mio.core.database.entity.SessionEntity
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.McpTransport
import com.mine.mio.core.model.MessageSource
import com.mine.mio.core.model.Modality
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.ReceiptPlacement
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderKind
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.SessionType
import com.mine.mio.core.model.ThinkingConfig
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.repository.security.ApiKeyCipher
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

// 实体 ↔ 领域模型映射：枚举存 .name 字符串（解析失败回退默认），可空引用用「空串 ↔ null」互转
// 时间戳/排序由各 RepositoryImpl 在 upsert 时补齐，不由映射负责

// ---- Provider ----

internal fun ProviderEntity.toDomain(cipher: ApiKeyCipher) = Provider(
    id = id,
    name = name,
    type = ProviderType.parseOrDefault(type),
    baseUrl = baseUrl,
    apiKey = cipher.decrypt(apiKey),
    path = path,
    enabled = enabled,
    // 旧行/坏值一律回落 MODEL：语音行由语音仓库显式写 VOICE
    kind = runCatching { ProviderKind.valueOf(kind) }.getOrDefault(ProviderKind.MODEL),
    thinkingPassback = thinkingPassback,
    protocolConfig = protocolConfig,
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
    protocolConfig = protocolConfig,
)

// ---- Model ----

private val thinkingJson = Json {
    encodeDefaults = true
    ignoreUnknownKeys = true
}

internal fun ModelInfo.toEntity() = ModelEntity(
    id = id,
    wireId = wireId,
    displayName = name,
    providerId = providerId,
    type = type.name,
    inputModalities = inputModalities.joinToString(",") { it.name },
    outputModalities = outputModalities.joinToString(",") { it.name },
    contextTokens = contextTokens,
    temperature = temperature,
    topP = topP,
    maxOutputTokens = maxOutputTokens,
    thinkingConfig = thinking?.let { thinkingJson.encodeToString(ThinkingConfig.serializer(), it) }.orEmpty(),
    capabilityConfig = capabilityConfig,
    enabled = true,
)

internal fun ModelEntity.toDomain(providerName: String) = ModelInfo(
    id = id,
    wireId = wireId.ifBlank { id },
    name = displayName,
    providerId = providerId,
    providerName = providerName,
    type = runCatching { ModelType.valueOf(type) }.getOrDefault(ModelType.CHAT),
    inputModalities = inputModalities.toModalities(),
    outputModalities = outputModalities.toModalities(),
    contextTokens = contextTokens,
    temperature = temperature,
    topP = topP,
    maxOutputTokens = maxOutputTokens,
    thinking = thinkingConfig.toThinkingConfig(),
    capabilityConfig = capabilityConfig,
)

private fun String.toThinkingConfig(): ThinkingConfig? =
    takeIf { it.isNotBlank() }?.let { raw ->
        runCatching { thinkingJson.decodeFromString(ThinkingConfig.serializer(), raw) }.getOrNull()
    }

private fun String.toModalities(): Set<Modality> =
    if (isBlank()) setOf(Modality.TEXT)
    else split(",").mapNotNull { runCatching { Modality.valueOf(it.trim()) }.getOrNull() }.toSet()

// ---- JSON 列表列编解码 ----

internal fun List<String>.toJsonArrayString(): String =
    JsonArray(map { JsonPrimitive(it) }).toString()

internal fun String.fromJsonArrayString(): List<String> =
    runCatching {
        val array = Json.parseToJsonElement(this) as? JsonArray ?: return emptyList()
        array.mapNotNull { el ->
            val p = el as? JsonPrimitive ?: return@mapNotNull null
            if (p.isString) p.content else null
        }
    }.getOrDefault(emptyList())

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
    sortOrder = sortOrder,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

// 实体 → 助手领域对象（纯身份 + 角色卡字段，不携带运行期配置）
internal fun AssistantEntity.toDomain(): Assistant = Assistant(
    id = id,
    name = name,
    avatar = avatar,
    description = description,
    personality = personality,
    scenario = scenario,
    firstMessage = firstMessage,
    mesExamples = mesExamples,
    alternateGreetings = alternateGreetings.fromJsonArrayString(),
)

// ---- Session ----

internal fun ChatSession.toEntity(
    createdAt: Long = 0L,
    updatedAt: Long = 0L,
) = SessionEntity(
    id = id,
    assistantId = assistantId.ifBlank { null },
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
    assistantId = assistantId.orEmpty(),
    modelId = config?.chatModelId?.ifBlank { null },
    createdAt = createdAt,
    updatedAt = updatedAt,
    pinned = pinned,
    parentSessionId = parentSessionId,
    originMessageId = originMessageId,
    config = config?.copy(workspaceCwd = workspaceCwd, workspaceBindingId = workspaceBindingId),
    sessionType = runCatching { SessionType.valueOf(sessionType) }.getOrDefault(SessionType.MAIN),
    depth = depth.coerceAtLeast(0),
    dispatchedByAutomation = automated,
)

internal fun MessageEntity.toDomain(
    parts: List<ChatMessagePart> = emptyList(),
): ChatMessage {
    val decoded = decodeMessageStats(statsJson)
    return ChatMessage(
        id = id,
        role = roleColumnToChatRole(role, id),
        parts = if (parts.isNotEmpty()) parts
        else buildList { if (preview.isNotBlank()) add(ChatMessagePart.Text(preview)) },
        slotId = slotId,
        slotOrder = slotOrder,
        versionIndex = versionIndex,
        isSelected = isSelected,
        modelId = modelId,
        // null/空白 = 旧行 / 用户输入：回落 user；非空统一去空白转小写，与 Rust mio-db 同口径
        source = normalizeMessageSource(source),
        receiptPlacement = receiptPlacement?.let { parseReceiptPlacement(it) },
        createdAt = createdAt,
        finishedAt = finishedAt,
        usage = decoded.usage,
        lastUsage = decoded.lastUsage,
        stats = decoded.stats,
    )
}

internal fun normalizeMessageSource(raw: String?): String =
    raw?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(java.util.Locale.ROOT) ?: MessageSource.USER

private fun parseReceiptPlacement(raw: String): ReceiptPlacement? = when (raw.trim().uppercase(java.util.Locale.ROOT)) {
    "SAME_RUN" -> ReceiptPlacement.SAME_RUN
    "NEW_RUN" -> ReceiptPlacement.NEW_RUN
    else -> null
}

// 单源忽略大小写+去空白解析数据库 role 字符串（供 Mappers / MessageRepositoryImpl / MessageTimeline 共用）。
internal fun tryParseChatRole(column: String): ChatRole? =
    when (column.trim().lowercase(java.util.Locale.ROOT)) {
        "user" -> ChatRole.User
        "assistant" -> ChatRole.Assistant
        else -> null
    }

// message.role 存列字符串 → ChatRole（忽略大小写，与 Rust mio-model 同口径）；未知值记 W 后回落 Assistant（时间线仍可读）
private fun roleColumnToChatRole(column: String, messageId: String): ChatRole =
    tryParseChatRole(column) ?: run {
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
    args = args.fromJsonArrayString(),
    headersJson = headersJson,
    enabled = enabled,
)
