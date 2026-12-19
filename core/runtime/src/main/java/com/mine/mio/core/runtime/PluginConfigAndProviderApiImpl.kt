package com.mine.mio.core.runtime

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.StorageStatsRepository
import com.mine.mio.core.domain.repository.UsageStatsRepository
import com.mine.mio.core.domain.repository.UserProfileRepository
import com.mine.mio.core.domain.tool.BackgroundJobCenter
import com.mine.mio.core.domain.tool.PluginBackgroundJobDto
import com.mine.mio.core.domain.tool.PluginConfigAndProviderApi
import com.mine.mio.core.domain.tool.PluginGlobalConfigDto
import com.mine.mio.core.domain.tool.PluginMcpServerDto
import com.mine.mio.core.domain.tool.PluginModelSummary
import com.mine.mio.core.domain.tool.PluginModelWriteDto
import com.mine.mio.core.domain.tool.PluginProviderDto
import com.mine.mio.core.domain.tool.PluginSelectionDto
import com.mine.mio.core.domain.tool.PluginStorageStatsDto
import com.mine.mio.core.domain.tool.PluginThemeDto
import com.mine.mio.core.domain.tool.PluginUsageStatsDto
import com.mine.mio.core.domain.tool.PluginUserProfileDto
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.McpTransport
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.UUID

// Batch C 宿主实现（core:runtime）：直连节点用户档案、统计/后台作业、服务商与 MCP 仓库。
class PluginConfigAndProviderApiImpl(
    private val userProfile: UserProfileRepository,
    private val config: ConfigRepository,
    private val selection: ChatSelection,
    private val usageStats: UsageStatsRepository,
    private val storageStats: StorageStatsRepository,
    private val jobCenter: BackgroundJobCenter,
    private val providers: ProviderRepository,
    private val models: ModelRepository,
    private val mcpServers: McpServerRepository,
    private val onMcpServerChanged: (String) -> Unit = {},
    private val themeProvider: suspend () -> PluginThemeDto = { PluginThemeDto("system", "default", false) },
) : PluginConfigAndProviderApi {

    override suspend fun getUserProfile(): PluginUserProfileDto {
        val p = userProfile.userProfile.first()
        return PluginUserProfileDto(p.name, p.avatar, p.persona)
    }

    override suspend fun getGlobalConfig(): PluginGlobalConfigDto {
        val g = config.global()
        return PluginGlobalConfigDto(g.chatModelId, g.presetId, g.workenvId, g.knowledgeBaseId, g.localTools)
    }

    override suspend fun getSelection(): PluginSelectionDto = PluginSelectionDto(
        modelId = selection.currentModelId.value,
        assistantId = selection.currentAssistantId.value,
        sessionId = selection.selectedSessionId.value.orEmpty(),
    )

    override suspend fun getTheme(): PluginThemeDto = themeProvider()

    override suspend fun updateUserProfile(patch: PluginUserProfileDto): PluginUserProfileDto {
        if (patch.name.isNotBlank()) userProfile.setProfileName(patch.name.trim())
        if (patch.avatar.isNotEmpty()) userProfile.setProfileAvatar(patch.avatar.trim())
        if (patch.persona.isNotEmpty()) userProfile.setProfilePersona(patch.persona)
        return getUserProfile()
    }

    override suspend fun updateGlobalConfig(patch: PluginGlobalConfigDto): PluginGlobalConfigDto {
        config.updateGlobal { cur ->
            cur.copy(
                chatModelId = patch.chatModelId.ifBlank { cur.chatModelId },
                presetId = patch.presetId.ifBlank { cur.presetId },
                workenvId = patch.workenvId.ifBlank { cur.workenvId },
                knowledgeBaseId = patch.knowledgeBaseId.ifBlank { cur.knowledgeBaseId },
                localTools = patch.localTools.ifEmpty { cur.localTools },
            )
        }
        return getGlobalConfig()
    }

    override suspend fun updateSelection(patch: PluginSelectionDto): PluginSelectionDto {
        if (patch.modelId.isNotBlank()) selection.selectModel(patch.modelId.trim())
        if (patch.assistantId.isNotBlank()) selection.selectAssistant(patch.assistantId.trim())
        if (patch.sessionId.isNotBlank()) selection.selectSession(patch.sessionId.trim())
        return getSelection()
    }

    override suspend fun getUsageStats(): PluginUsageStatsDto {
        val u = usageStats.load()
        return PluginUsageStatsDto(u.todayTokens, u.totalTokens, u.todayMessages, u.totalMessages)
    }

    override suspend fun getStorageStats(): PluginStorageStatsDto {
        val s = storageStats.computeStats()
        return PluginStorageStatsDto(
            textBytes = s.textBytes,
            imageBytes = s.imageBytes,
            documentBytes = s.documentBytes,
            totalBytes = s.totalBytes,
            textCharCount = s.textCharCount,
            imageCount = s.imageCount,
            documentCount = s.documentCount,
        )
    }

    override suspend fun listBackgroundJobs(): List<PluginBackgroundJobDto> =
        jobCenter.jobs.value.map { j ->
            PluginBackgroundJobDto(
                id = j.id,
                kind = j.kind.name.lowercase(),
                title = j.title,
                state = j.state,
                sessionId = j.sessionId,
                startedAt = j.startedAt,
                finishedAt = j.finishedAt,
                summary = j.summary,
                error = j.error,
            )
        }

    override suspend fun listProviders(): List<PluginProviderDto> =
        providers.providers.first().map(::toProviderDto)

    override suspend fun getProvider(id: String): PluginProviderDto? =
        providers.getById(id.trim())?.let(::toProviderDto)

    override suspend fun upsertProvider(dto: PluginProviderDto): PluginProviderDto {
        val id = dto.id.trim().ifBlank { UUID.randomUUID().toString() }
        val name = dto.name.trim().ifBlank { throw IllegalArgumentException("服务商名称不能为空") }
        val type = ProviderType.entries.firstOrNull { it.name.equals(dto.type.trim(), ignoreCase = true) } ?: ProviderType.OpenAI
        val existing = providers.getById(id)
        val incomingKey = dto.apiKey.trim()
        val effectiveApiKey = if (isRedactedPlaceholder(incomingKey)) {
            existing?.apiKey.orEmpty()
        } else {
            incomingKey
        }
        val model = Provider(
            id = id,
            name = name,
            type = type,
            baseUrl = dto.baseUrl.trim(),
            apiKey = effectiveApiKey,
            path = dto.path.trim(),
            enabled = dto.enabled,
            thinkingPassback = dto.thinkingPassback,
            protocolConfig = existing?.protocolConfig.orEmpty(),
        )
        providers.upsert(model)
        return toProviderDto(model)
    }

    override suspend fun deleteProvider(id: String): Boolean {
        val key = id.trim()
        if (providers.getById(key) == null) return false
        providers.delete(key)
        return true
    }

    override suspend fun upsertModel(dto: PluginModelWriteDto): PluginModelSummary {
        val wireId = dto.wireId.trim().ifBlank { throw IllegalArgumentException("模型 wireId 不能为空") }
        val providerId = dto.providerId.trim().ifBlank { throw IllegalArgumentException("模型 providerId 不能为空") }
        val provider = providers.getById(providerId) ?: throw IllegalArgumentException("所属服务商不存在：$providerId")
        val type = ModelType.entries.firstOrNull { it.name.equals(dto.type.trim(), ignoreCase = true) } ?: ModelType.CHAT
        val id = dto.id.trim().ifBlank { UUID.randomUUID().toString() }
        val info = ModelInfo(
            id = id,
            wireId = wireId,
            name = dto.name.trim().ifBlank { wireId },
            providerId = providerId,
            providerName = provider.name,
            type = type,
            contextTokens = dto.contextTokens.coerceAtLeast(0),
        )
        models.upsert(info)
        return PluginModelSummary(info.id, info.displayName, info.providerId, info.providerName, info.wireId)
    }

    override suspend fun deleteModel(id: String): Boolean {
        val key = id.trim()
        if (models.getById(key) == null) return false
        models.delete(key)
        return true
    }

    override suspend fun listMcpServers(): List<PluginMcpServerDto> =
        mcpServers.servers.first().map(::toMcpDto)

    override suspend fun getMcpServer(id: String): PluginMcpServerDto? =
        mcpServers.getById(id.trim())?.let(::toMcpDto)

    override suspend fun upsertMcpServer(dto: PluginMcpServerDto): PluginMcpServerDto {
        val id = dto.id.trim().ifBlank { UUID.randomUUID().toString() }
        val name = dto.name.trim().ifBlank { throw IllegalArgumentException("MCP 服务器名称不能为空") }
        val transport = McpTransport.entries.firstOrNull { it.name.equals(dto.transport.trim(), ignoreCase = true) } ?: McpTransport.HTTP
        val existing = mcpServers.getById(id)
        val mergedHeaders = mergeRedactedHeaders(dto.headersJson, existing?.headersJson.orEmpty())
        val server = McpServer(
            id = id,
            name = name,
            transport = transport,
            url = dto.url.trim(),
            command = dto.command.trim(),
            args = dto.args,
            headersJson = mergedHeaders,
            enabled = dto.enabled,
        )
        mcpServers.upsert(server)
        onMcpServerChanged(id)
        return toMcpDto(server)
    }

    override suspend fun deleteMcpServer(id: String): Boolean {
        val key = id.trim()
        if (mcpServers.getById(key) == null) return false
        mcpServers.delete(key)
        onMcpServerChanged(key)
        return true
    }

    private fun toProviderDto(p: Provider) = PluginProviderDto(
        id = p.id, name = p.name, type = p.type.name, baseUrl = p.baseUrl,
        apiKey = redactSecret(p.apiKey),
        path = p.path, enabled = p.enabled, thinkingPassback = p.thinkingPassback,
    )

    private fun toMcpDto(s: McpServer) = PluginMcpServerDto(
        id = s.id, name = s.name, transport = s.transport.name, url = s.url,
        command = s.command, args = s.args, headersJson = redactHeadersJson(s.headersJson), enabled = s.enabled,
    )

    private fun redactSecret(secret: String): String =
        if (secret.isBlank()) "" else REDACTED_MASK

    private fun isRedactedPlaceholder(raw: String): Boolean =
        raw == REDACTED_MASK || (raw.startsWith("••") && raw.length <= 12)

    private fun redactHeadersJson(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val parsed = runCatching { Json.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
            ?: return REDACTED_MASK
        val redacted = parsed.mapValues { (_, v) ->
            val s = (v as? JsonPrimitive)?.contentOrNull.orEmpty()
            JsonPrimitive(if (s.isBlank()) "" else REDACTED_MASK)
        }
        return Json.encodeToString(JsonObject(redacted))
    }

    private fun mergeRedactedHeaders(incomingRaw: String, existingRaw: String): String {
        val incoming = incomingRaw.trim()
        if (incoming.isEmpty()) return ""
        if (isRedactedPlaceholder(incoming)) return existingRaw
        val inObj = runCatching { Json.parseToJsonElement(incoming) as? JsonObject }.getOrNull()
            ?: return incoming
        val oldObj = runCatching { Json.parseToJsonElement(existingRaw.trim()) as? JsonObject }.getOrNull()
            ?: JsonObject(emptyMap())
        val merged = inObj.mapValues { (k, v) ->
            val s = (v as? JsonPrimitive)?.contentOrNull
            if (s != null && isRedactedPlaceholder(s) && k in oldObj) oldObj.getValue(k) else v
        }
        return Json.encodeToString(JsonObject(merged))
    }

    private companion object {
        const val REDACTED_MASK = "***"
    }
}
