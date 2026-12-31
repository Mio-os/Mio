package com.mine.mio.core.remote

import com.mine.mio.core.domain.coroutines.runSuspendCatching

import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionForkRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.RestoreCheckpointResult
import com.mine.mio.core.model.WorkspaceCheckpoint
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ReceiptPlacement
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SessionTimeline
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.model.TimelineWindow
import com.mine.mio.core.model.TimelineWindowRequest
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.WorkspaceConfig
import com.mine.mio.core.model.readStreamBounded
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.server.api.AppendUserDto
import com.mine.mio.core.server.api.AttachmentRefQueryDto
import com.mine.mio.core.server.api.BatchPinnedDto
import com.mine.mio.core.server.api.BoolResponseDto
import com.mine.mio.core.server.api.EditPartsDto
import com.mine.mio.core.server.api.IdListDto
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.NameDto
import com.mine.mio.core.server.api.RenameDto
import com.mine.mio.core.server.api.SelectionDto
import com.mine.mio.core.server.api.ServerEvent
import com.mine.mio.core.server.api.SessionBranchResponseDto
import com.mine.mio.core.server.api.SetPinnedDto
import com.mine.mio.core.server.api.SetSelectionDto
import com.mine.mio.core.server.api.UnfoldSummaryDto
import com.mine.mio.core.server.api.WorkspaceConfigDto
import kotlinx.serialization.json.JsonObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

internal class RemoteProviderRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    diskSlot: SwrDiskSlot<List<Provider>>? = null,
) : ProviderRepository {
    private val providersFlow =
        remoteObservedFlow(stream, InvalidateScopes.PROVIDERS, diskSlot = diskSlot) { client.get<List<Provider>>("/providers") }

    override val providers: Flow<List<Provider>> = providersFlow

    override suspend fun getById(id: String): Provider? = client.getOrNull("/providers/${enc(id)}")
    override suspend fun upsert(provider: Provider) {
        client.put<Provider, Provider>("/providers/${enc(provider.id)}", provider)
        providersFlow.refreshNow()
    }
    override suspend fun delete(id: String) {
        client.delete<BoolResponseDto>("/providers/${enc(id)}")
        providersFlow.refreshNow()
    }
    override suspend fun reorder(orderedIds: List<String>) {
        client.post<IdListDto, BoolResponseDto>("/providers/reorder", IdListDto(orderedIds))
        providersFlow.refreshNow()
    }
}

internal class RemoteModelRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    diskSlot: SwrDiskSlot<List<ModelInfo>>? = null,
) : ModelRepository {
    private val snapshot = MutableStateFlow<List<ModelInfo>>(emptyList())
    private val cachedFlow: RemoteCachedFlow<List<ModelInfo>> =
        remoteObservedFlow(stream, InvalidateScopes.MODELS, diskSlot = diskSlot) {
            client.get<List<ModelInfo>>("/models").also { snapshot.value = it }
        }

    init {
        cachedFlow.currentOrNull()?.let { snapshot.value = it }
    }

    suspend fun prewarm() {
        cachedFlow.refreshNow()
        cachedFlow.currentOrNull()?.let { snapshot.value = it }
    }

    override val models: Flow<List<ModelInfo>> = cachedFlow

    override fun modelsSnapshot(): List<ModelInfo> = snapshot.value
    override suspend fun getById(id: String): ModelInfo? = client.getOrNull("/models/${enc(id)}")
    override suspend fun getByProvider(providerId: String): List<ModelInfo> =
        client.get("/models?providerId=${enc(providerId)}")
    override suspend fun upsert(model: ModelInfo) {
        if (model.id.isBlank()) {
            client.post<ModelInfo, ModelInfo>("/models", model)
        } else {
            client.put<ModelInfo, ModelInfo>("/models/${enc(model.id)}", model)
        }
        prewarm()
    }
    override suspend fun delete(id: String) {
        client.delete<BoolResponseDto>("/models/${enc(id)}")
        prewarm()
    }
}

internal class RemoteAssistantRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    private val assetCacheDir: java.io.File? = null,
    diskSlot: SwrDiskSlot<List<Assistant>>? = null,
) : AssistantRepository {
    private val snapshot = MutableStateFlow<List<Assistant>>(emptyList())
    private val cachedToServerPath = ConcurrentHashMap<String, String>()
    private val cachedFlow: RemoteCachedFlow<List<Assistant>> =
        remoteObservedFlow(stream, InvalidateScopes.ASSISTANTS, diskSlot = diskSlot) {
            assistantsNow().also { snapshot.value = it }
        }

    init {
        cachedFlow.currentOrNull()?.let { snapshot.value = it }
    }

    suspend fun prewarm() {
        cachedFlow.refreshNow()
        cachedFlow.currentOrNull()?.let { snapshot.value = it }
    }

    override val assistants: Flow<List<Assistant>> = cachedFlow

    override fun assistantsSnapshot(): List<Assistant> = snapshot.value
    override suspend fun assistantsNow(): List<Assistant> =
        client.get<List<Assistant>>("/assistants")
            .map { resolveAssetsForDisplay(it) }
            .also { snapshot.value = it }

    override suspend fun getById(id: String): Assistant? =
        client.getOrNull<Assistant>("/assistants/${enc(id)}")?.let { resolveAssetsForDisplay(it) }

    override suspend fun upsert(assistant: Assistant) {
        val synced = uploadLocalAssets(assistant)
        client.put<Assistant, Assistant>("/assistants/${enc(synced.id)}", synced)
        prewarm()
    }
    override suspend fun delete(id: String) {
        client.delete<BoolResponseDto>("/assistants/${enc(id)}")
        prewarm()
    }
    override suspend fun copy(id: String): Assistant? = runSuspendCatching {
        client.postEmpty<Assistant>("/assistants/${enc(id)}/copy")
            .let { resolveAssetsForDisplay(it) }
            .also { prewarm() }
    }.getOrNull()

    // 上传本机新选的头像到 Server assistant_assets/，绝不把手机私有路径直接 PUT 进远端库。
    private suspend fun uploadLocalAssets(assistant: Assistant): Assistant {
        val avatar = syncOutgoingAsset(assistant.id, "avatar", assistant.avatar)
        return if (avatar == assistant.avatar) assistant else assistant.copy(avatar = avatar)
    }

    private suspend fun syncOutgoingAsset(assistantId: String, kind: String, value: String): String {
        if (value.isBlank() || value.startsWith("http://", ignoreCase = true) || value.startsWith("https://", ignoreCase = true)) return value
        cachedToServerPath[value]?.let { return it }
        val localPath = if (value.startsWith("file://", ignoreCase = true)) value.substring("file://".length) else value
        val file = java.io.File(localPath)
        if (!file.isFile || file.length() <= 0L) return value
        val ext = file.extension.lowercase().ifBlank { "jpg" }
        val bytes = runSuspendCatching {
            withContext(Dispatchers.IO) {
                file.inputStream().use { readStreamBounded(it, maxBytes = 10 * 1024 * 1024, label = "助手头像") }
            }
        }.getOrNull() ?: return value
        val uploaded = runSuspendCatching {
            client.postBytesForJson<NameDto>(
                "/assistants/${enc(assistantId)}/asset/$kind?ext=${enc(ext)}",
                bytes,
            ).name
        }.getOrNull() ?: return value
        cacheAssetBytes(assistantId, kind, uploaded, bytes)
        return uploaded
    }

    // 拉取远端助手时将服务端头像路径同步缓存至 cacheDir/remote-assistant-assets/<nodeId>/ 供本地 Coil 直出。
    private suspend fun resolveAssetsForDisplay(assistant: Assistant): Assistant {
        if (assetCacheDir == null) return assistant
        val avatar = resolveIncomingAsset(assistant.id, "avatar", assistant.avatar)
        return if (avatar == assistant.avatar) assistant else assistant.copy(avatar = avatar)
    }

    private suspend fun resolveIncomingAsset(assistantId: String, kind: String, serverPath: String): String {
        if (
            serverPath.isBlank() ||
            serverPath.startsWith("http://", ignoreCase = true) ||
            serverPath.startsWith("https://", ignoreCase = true) ||
            ('/' !in serverPath && '\\' !in serverPath)
        ) return serverPath
        val target = assetCacheFile(assistantId, kind, serverPath) ?: return serverPath
        if (target.isFile && target.length() > 0L) {
            cachedToServerPath[target.absolutePath] = serverPath
            return target.absolutePath
        }
        val bytes = runSuspendCatching {
            client.getBytesOrNull("/assistants/${enc(assistantId)}/asset/$kind")
        }.getOrNull() ?: return serverPath
        if (bytes.isEmpty()) return serverPath
        return cacheAssetBytes(assistantId, kind, serverPath, bytes) ?: serverPath
    }

    private suspend fun cacheAssetBytes(assistantId: String, kind: String, serverPath: String, bytes: ByteArray): String? {
        val target = assetCacheFile(assistantId, kind, serverPath) ?: return null
        return withContext(Dispatchers.IO) {
            runCatching {
                target.parentFile?.mkdirs()
                val tmp = java.io.File(target.parentFile, "${target.name}.tmp")
                tmp.writeBytes(bytes)
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) tmp.delete()
                if (target.isFile) {
                    cachedToServerPath[target.absolutePath] = serverPath
                    target.absolutePath
                } else null
            }.getOrNull()
        }
    }

    private fun assetCacheFile(assistantId: String, kind: String, serverPath: String): java.io.File? {
        val dir = assetCacheDir ?: return null
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest("$assistantId|$kind|$serverPath".toByteArray(Charsets.UTF_8))
            .take(12)
            .joinToString("") { "%02x".format(it) }
        val ext = serverPath.substringAfterLast('.', "").lowercase()
            .takeIf { it in setOf("jpg", "jpeg", "png", "webp", "gif") } ?: "jpg"
        return java.io.File(dir, "${kind}_$digest.$ext")
    }
}

internal class RemoteSessionRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    private val flowRegistry: RemoteFlowRegistry = RemoteFlowRegistry(stream),
    mainSessionsDiskSlot: SwrDiskSlot<List<ChatSession>>? = null,
    private val snapshotStore: RemoteNodeSnapshotStore? = null,
) : SessionRepository {
    private val mainSessionsFlow =
        remoteObservedFlow(stream, InvalidateScopes.SESSIONS, diskSlot = mainSessionsDiskSlot) {
            client.get<List<ChatSession>>("/sessions")
        }

    override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> =
        flowRegistry.getOrCreate("sessions:assistant:$assistantId", InvalidateScopes.SESSIONS) {
            client.get("/sessions?assistantId=${enc(assistantId)}")
        }
    override fun observeMainSessions(): Flow<List<ChatSession>> = mainSessionsFlow
    override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> =
        flowRegistry.getOrCreate("sessions:children:$parentSessionId", InvalidateScopes.SESSIONS) {
            client.get("/sessions?parentSessionId=${enc(parentSessionId)}")
        }
    override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> =
        client.get<IdListDto>("/assistants/${enc(assistantId)}/session-ids").ids
    override suspend fun mainSessionIds(): List<String> =
        client.get<List<ChatSession>>("/sessions").map { it.id }
    override suspend fun getById(id: String): ChatSession? = client.getOrNull("/sessions/${enc(id)}")
    override fun observeById(id: String): Flow<ChatSession?> =
        flowRegistry.getOrCreate("sessions:byId:$id", InvalidateScopes.SESSIONS) { getById(id) }
    override suspend fun latestWithMessages(assistantId: String): ChatSession? =
        client.get<List<ChatSession>>("/sessions?assistantId=${enc(assistantId)}").firstOrNull()
    private suspend fun refreshSessions() {
        mainSessionsFlow.refreshNow()
        flowRegistry.refreshByScope(InvalidateScopes.SESSIONS)
    }
    override suspend fun upsert(session: ChatSession) {
        client.put<ChatSession, ChatSession>("/sessions/${enc(session.id)}", session)
        refreshSessions()
    }
    override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) {
        val existing = getById(sessionId) ?: return
        val next = transform(existing.config)
        if (next != existing.config) {
            client.put<SessionConfig, SessionConfig>("/sessions/${enc(sessionId)}/config", next)
            refreshSessions()
        }
    }
    override suspend fun resetConfigToGlobal(sessionId: String) {
        client.postEmpty<BoolResponseDto>("/sessions/${enc(sessionId)}/config/reset")
        refreshSessions()
    }
    override suspend fun delete(id: String) {
        client.delete<BoolResponseDto>("/sessions/${enc(id)}")
        snapshotStore?.removeSessionWindow(id)
        refreshSessions()
    }
    override suspend fun delete(ids: List<String>) {
        client.post<IdListDto, BoolResponseDto>("/sessions/batch-delete", IdListDto(ids))
        ids.forEach { snapshotStore?.removeSessionWindow(it) }
        refreshSessions()
    }
    override suspend fun setPinned(id: String, pinned: Boolean) {
        client.patch<SetPinnedDto, BoolResponseDto>("/sessions/${enc(id)}/pinned", SetPinnedDto(pinned))
        refreshSessions()
    }
    override suspend fun setPinned(ids: List<String>, pinned: Boolean) {
        client.post<BatchPinnedDto, BoolResponseDto>("/sessions/batch-pin", BatchPinnedDto(ids, pinned))
        refreshSessions()
    }
    override suspend fun rename(id: String, title: String) {
        client.patch<RenameDto, BoolResponseDto>("/sessions/${enc(id)}/title", RenameDto(title))
        refreshSessions()
    }
    override suspend fun setAssistant(id: String, assistantId: String?) {
        client.patch<NameDto, BoolResponseDto>("/sessions/${enc(id)}/assistant", NameDto(assistantId.orEmpty()))
        refreshSessions()
    }
    override suspend fun touch(id: String) {
        client.postEmpty<BoolResponseDto>("/sessions/${enc(id)}/touch")
        refreshSessions()
    }
    override suspend fun sweepOrphanChildren() = Unit
    override suspend fun sweepDerivedSessions(cutoff: Long): Int = 0
    override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) = Unit
    override suspend fun listCheckpoints(sessionId: String, limit: Int): List<WorkspaceCheckpoint> =
        runSuspendCatching {
            client.get<List<WorkspaceCheckpoint>>("/sessions/${enc(sessionId)}/checkpoints?limit=$limit")
        }.getOrDefault(emptyList())
    override suspend fun restoreCheckpoint(sessionId: String, checkpointId: String): RestoreCheckpointResult =
        client.postEmpty<RestoreCheckpointResult>("/sessions/${enc(sessionId)}/checkpoints/${enc(checkpointId)}/restore")
            .also { refreshSessions() }
}

internal class RemoteMessageRepository(
    private val client: RemoteHttpClient,
    private val snapshotStore: RemoteNodeSnapshotStore? = null,
) : MessageRepository {
    override suspend fun getTimeline(sessionId: String): SessionTimeline =
        client.get("/sessions/${enc(sessionId)}/messages")
    override suspend fun getWindow(sessionId: String, request: TimelineWindowRequest): TimelineWindow {
        val window: TimelineWindow = client.post("/sessions/${enc(sessionId)}/messages/window", request)
        if (window.newerCount == 0) {
            snapshotStore?.writeSessionWindow(sessionId, window)
        }
        return window
    }
    override fun cachedTailWindow(sessionId: String): TimelineWindow? =
        snapshotStore?.readSessionWindow(sessionId)
    override suspend fun hasAnyMessage(sessionId: String): Boolean =
        client.get<BoolResponseDto>("/sessions/${enc(sessionId)}/messages/exists").ok
    override suspend fun hasUserMessage(sessionId: String): Boolean =
        getTimeline(sessionId).messages.any { it.role == ChatRole.User }
    override suspend fun appendUser(
        sessionId: String,
        id: String,
        parts: List<ChatMessagePart>,
        source: String,
    ): ChatMessage = client.post("/sessions/${enc(sessionId)}/messages/user", AppendUserDto(id, parts, source))
    override suspend fun setReceiptPlacement(receiptIds: List<String>, placement: ReceiptPlacement?) = Unit
    override suspend fun seedGreeting(sessionId: String, groupId: String, texts: List<String>, selectedIndex: Int, createdAt: Long): ChatMessage =
        throw UnsupportedOperationException("Remote greeting seeding is server-owned")
    override suspend fun appendAssistant(sessionId: String, id: String, parts: List<ChatMessagePart>, modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?, createdAt: Long, finishedAt: Long?): ChatMessage =
        throw UnsupportedOperationException("Remote assistant persistence is server-owned")
    override suspend fun regenerate(existingId: String, id: String, parts: List<ChatMessagePart>, modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?, createdAt: Long, finishedAt: Long?): ChatMessage =
        throw UnsupportedOperationException("Remote regenerate persistence is server-owned")
    override suspend fun insertSummary(sessionId: String, id: String, content: String, foldedFromId: String, foldedToId: String, modelId: String?): ChatMessage =
        throw UnsupportedOperationException("Remote summary persistence is server-owned")
    override suspend fun unfoldSummary(summaryId: String) {
        client.post<UnfoldSummaryDto, BoolResponseDto>("/messages/unfold-summary", UnfoldSummaryDto(summaryId))
    }
    override suspend fun versionsOf(messageId: String): List<ChatMessage> =
        client.get("/messages/${enc(messageId)}/versions")
    override suspend fun selectVersion(messageId: String) {
        client.postEmpty<BoolResponseDto>("/messages/${enc(messageId)}/select")
    }
    override suspend fun delete(messageId: String) {
        client.delete<BoolResponseDto>("/messages/${enc(messageId)}")
    }
    override suspend fun editMessage(messageId: String, parts: List<ChatMessagePart>): ChatMessage =
        client.put("/messages/${enc(messageId)}", EditPartsDto(parts))
    override suspend fun resetAfter(messageId: String) {
        client.postEmpty<BoolResponseDto>("/messages/${enc(messageId)}/reset-after")
    }
    override suspend fun resetFrom(messageId: String) {
        throw UnsupportedOperationException("Remote resetFrom is server-owned")
    }
    override suspend fun isAttachmentReferenced(path: String): Boolean =
        client.post<AttachmentRefQueryDto, BoolResponseDto>("/messages/attachment-referenced", AttachmentRefQueryDto(path)).ok
}

internal class RemoteConfigRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    diskSlot: SwrDiskSlot<SessionConfig>? = null,
) : ConfigRepository {
    private val globalFlow = remoteObservedFlow(stream, InvalidateScopes.CONFIG, diskSlot = diskSlot) { global() }
    private val wsFlows = ConcurrentHashMap<String, RemoteCachedFlow<WorkspaceConfig>>()
    override fun observeGlobal(): Flow<SessionConfig> = globalFlow
    override suspend fun global(): SessionConfig = client.get("/config")
    override suspend fun updateGlobal(transform: (SessionConfig) -> SessionConfig) {
        val current = global()
        val next = transform(current)
        if (next != current) {
            client.put<SessionConfig, SessionConfig>("/config", next)
            globalFlow.refreshNow()
            wsFlows.entries.toList().forEach { (wsId, flow) ->
                try {
                    flow.refreshNow()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: RemoteApiException) {
                    if (e.statusCode == 404) {
                        wsFlows.remove(wsId, flow)
                    } else {
                        MineLog.w("RemoteConfigRepository", "刷新工作区默认配置失败: $wsId", e)
                    }
                } catch (e: Exception) {
                    MineLog.w("RemoteConfigRepository", "刷新工作区默认配置异常: $wsId", e)
                }
            }
        }
    }
    override fun observeWorkspaceConfig(workspaceId: String): Flow<WorkspaceConfig> {
        val ws = workspaceId.trim()
        if (ws.isEmpty()) return super.observeWorkspaceConfig(ws)
        return wsFlows.computeIfAbsent(ws) { key ->
            remoteObservedFlow(stream, InvalidateScopes.WORKSPACE, InvalidateScopes.CONFIG) { workspaceConfig(key) }
        }
    }
    override suspend fun workspaceConfig(workspaceId: String): WorkspaceConfig {
        val ws = workspaceId.trim()
        if (ws.isEmpty()) return super.workspaceConfig(ws)
        val dto = client.get<WorkspaceConfigDto>("/workspaces/${enc(ws)}/config")
        return WorkspaceConfig(effective = dto.effective, overrides = dto.overrides)
    }
    override suspend fun updateWorkspaceConfig(workspaceId: String, patch: JsonObject): WorkspaceConfig {
        val ws = workspaceId.trim()
        require(ws.isNotEmpty()) { "workspaceId 不能为空" }
        val dto = client.put<JsonObject, WorkspaceConfigDto>("/workspaces/${enc(ws)}/config", patch)
        wsFlows[ws]?.refreshNow()
        return WorkspaceConfig(effective = dto.effective, overrides = dto.overrides)
    }
    override suspend fun resetWorkspaceConfig(workspaceId: String): WorkspaceConfig {
        val ws = workspaceId.trim()
        require(ws.isNotEmpty()) { "workspaceId 不能为空" }
        val dto = client.postEmpty<WorkspaceConfigDto>("/workspaces/${enc(ws)}/config/reset")
        wsFlows[ws]?.refreshNow()
        return WorkspaceConfig(effective = dto.effective, overrides = dto.overrides)
    }
    override suspend fun deleteWorkspaceConfig(workspaceId: String) {
        wsFlows.remove(workspaceId.trim())
    }
}

internal class RemoteSelectionStore(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    private val diskSlot: SwrDiskSlot<StartupSnapshot>? = null,
) : SelectionStore {
    private val cached = MutableStateFlow(StartupSnapshot())
    private val observedFlow: RemoteCachedFlow<StartupSnapshot> =
        remoteObservedFlow(stream, InvalidateScopes.SELECTION, diskSlot = diskSlot) {
            val dto = client.get<SelectionDto>("/selection")
            StartupSnapshot(dto.modelId, dto.assistantId, dto.sessionId, dto.restoreLastSession).also { cached.value = it }
        }

    init {
        observedFlow.currentOrNull()?.let { cached.value = it }
    }

    suspend fun prewarm() {
        observedFlow.refreshNow()
        observedFlow.currentOrNull()?.let { cached.value = it }
    }

    private val observed: Flow<StartupSnapshot> = observedFlow

    override val modelId: Flow<String> = observed.map { it.modelId }.distinctUntilChanged()
    override val assistantId: Flow<String> = observed.map { it.assistantId }.distinctUntilChanged()
    override val sessionId: Flow<String> = observed.map { it.sessionId }.distinctUntilChanged()

    override suspend fun setModelId(id: String) {
        updateCached(cached.value.copy(modelId = id))
        client.put<SetSelectionDto, BoolResponseDto>("/selection", SetSelectionDto(modelId = id))
    }
    override suspend fun setAssistantId(id: String) {
        updateCached(cached.value.copy(assistantId = id))
        client.put<SetSelectionDto, BoolResponseDto>("/selection", SetSelectionDto(assistantId = id))
    }
    override suspend fun setSessionId(id: String) {
        updateCached(cached.value.copy(sessionId = id))
        client.put<SetSelectionDto, BoolResponseDto>("/selection", SetSelectionDto(sessionId = id))
    }
    override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) {
        updateCached(cached.value.copy(assistantId = assistantId, sessionId = sessionId))
        client.put<SetSelectionDto, BoolResponseDto>("/selection", SetSelectionDto(assistantId = assistantId, sessionId = sessionId))
    }
    override fun startupSnapshot(): StartupSnapshot = cached.value
    override fun syncStartupMirror(snapshot: StartupSnapshot) {
        updateCached(snapshot)
    }

    private fun updateCached(next: StartupSnapshot) {
        cached.value = next
        observedFlow.updateLocal(next)
    }
}

internal class RemoteSessionForkRepository(
    private val client: RemoteHttpClient,
) : SessionForkRepository {
    override suspend fun branchSession(sourceId: String): String? =
        client.postEmpty<SessionBranchResponseDto>("/sessions/${enc(sourceId)}/branch").sessionId
    override suspend fun forkWindow(sourceSessionId: String, targetSessionId: String, messageIds: List<String>, requireComplete: Boolean) {
        throw UnsupportedOperationException("forkWindow is server-internal")
    }
    override suspend fun forkFull(sourceSessionId: String, targetSessionId: String) {
        throw UnsupportedOperationException("forkFull is server-internal")
    }
}

internal fun enc(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
