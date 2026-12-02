package com.mine.mio.core.remote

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
import com.mine.mio.core.model.ChatSession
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
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private sealed interface RemoteCacheSlot<out T> {
    data object Unloaded : RemoteCacheSlot<Nothing>
    data class Loaded<T>(val value: T) : RemoteCacheSlot<T>
}

/**
 * 节点生命周期内热缓存 + SSE 失效后台静默刷新流（SWR）：
 * - 命中缓存时新订阅者 0ms 同步吐出首帧，避免进页先闪「暂无」或骨架；
 * - 未命中时触发单飞拉取（不发射假空值），回包后广播给所有订阅者；
 * - 收到对应 scope / ALL 的 Invalidate 事件后在后台静默刷新并原地更新 StateFlow；
 * - 随 ServerEventStream.close() 自动释放，零跨节点串味。
 */
internal class RemoteCachedFlow<T>(
    private val stream: ServerEventStream,
    private val scopeKeys: Set<String>,
    private val loader: suspend () -> T,
) : Flow<T> {
    private val slot = MutableStateFlow<RemoteCacheSlot<T>>(RemoteCacheSlot.Unloaded)
    private val refreshLock = Mutex()
    private val refreshSignal = Channel<Unit>(Channel.CONFLATED)
    private val watching = AtomicBoolean(false)

    fun prewarm() {
        ensureWatching()
        if (slot.value is RemoteCacheSlot.Unloaded) {
            refreshSignal.trySend(Unit)
        }
    }

    private fun ensureWatching() {
        if (!watching.compareAndSet(false, true)) return
        stream.scope.launch {
            for (ignored in refreshSignal) {
                refresh()
            }
        }
        stream.scope.launch {
            stream.events
                .filter { env ->
                    val ev = env.event
                    ev is ServerEvent.Invalidate && (ev.scope in scopeKeys || ev.scope == InvalidateScopes.ALL)
                }
                .collect { refreshSignal.trySend(Unit) }
        }
    }

    internal suspend fun refreshNow() = refresh()

    private suspend fun refresh() {
        refreshLock.withLock {
            runCatching { loader() }.onSuccess { value ->
                slot.value = RemoteCacheSlot.Loaded(value)
            }
        }
    }

    override suspend fun collect(collector: FlowCollector<T>) {
        ensureWatching()
        if (slot.value is RemoteCacheSlot.Unloaded) {
            stream.scope.launch { refresh() }
        }
        slot.collect { current ->
            if (current is RemoteCacheSlot.Loaded<T>) {
                collector.emit(current.value)
            }
        }
    }
}

internal fun <T> remoteObservedFlow(
    stream: ServerEventStream,
    vararg scopeKeys: String,
    loader: suspend () -> T,
): RemoteCachedFlow<T> = RemoteCachedFlow(stream, scopeKeys.toSet(), loader)

internal class RemoteProviderRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
) : ProviderRepository {
    override val providers: Flow<List<Provider>> =
        remoteObservedFlow(stream, InvalidateScopes.PROVIDERS) { client.get("/providers") }

    override suspend fun getById(id: String): Provider? = client.getOrNull("/providers/${enc(id)}")
    override suspend fun upsert(provider: Provider) {
        client.put<Provider, Provider>("/providers/${enc(provider.id)}", provider)
    }
    override suspend fun delete(id: String) {
        client.delete<BoolResponseDto>("/providers/${enc(id)}")
    }
    override suspend fun reorder(orderedIds: List<String>) {
        client.post<IdListDto, BoolResponseDto>("/providers/reorder", IdListDto(orderedIds))
    }
}

internal class RemoteModelRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
) : ModelRepository {
    private val snapshot = MutableStateFlow<List<ModelInfo>>(emptyList())

    suspend fun prewarm() {
        runCatching { client.get<List<ModelInfo>>("/models") }.onSuccess { snapshot.value = it }
    }

    override val models: Flow<List<ModelInfo>> = remoteObservedFlow(stream, InvalidateScopes.MODELS) {
        client.get<List<ModelInfo>>("/models").also { snapshot.value = it }
    }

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
) : AssistantRepository {
    private val snapshot = MutableStateFlow<List<Assistant>>(emptyList())
    private val cachedToServerPath = ConcurrentHashMap<String, String>()

    suspend fun prewarm() {
        runCatching { assistantsNow() }.onSuccess { snapshot.value = it }
    }

    override val assistants: Flow<List<Assistant>> = remoteObservedFlow(stream, InvalidateScopes.ASSISTANTS) {
        assistantsNow().also { snapshot.value = it }
    }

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
    override suspend fun copy(id: String): Assistant? = runCatching {
        client.postEmpty<Assistant>("/assistants/${enc(id)}/copy")
            .let { resolveAssetsForDisplay(it) }
            .also { prewarm() }
    }.getOrNull()
    override suspend fun assistantConfig(id: String): SessionConfig =
        client.get("/assistants/${enc(id)}/config")
    override suspend fun updateAssistantConfig(id: String, transform: (SessionConfig) -> SessionConfig) {
        val current = assistantConfig(id)
        val updated = transform(current)
        if (updated != current) {
            client.put<SessionConfig, SessionConfig>("/assistants/${enc(id)}/config", updated)
        }
    }

    // 上传本机新选的头像/背景图到 Server assistant_assets/，绝不把手机私有路径直接 PUT 进远端库。
    private suspend fun uploadLocalAssets(assistant: Assistant): Assistant {
        val avatar = syncOutgoingAsset(assistant.id, "avatar", assistant.avatar)
        val background = syncOutgoingAsset(assistant.id, "background", assistant.background)
        return if (avatar == assistant.avatar && background == assistant.background) assistant
        else assistant.copy(avatar = avatar, background = background)
    }

    private suspend fun syncOutgoingAsset(assistantId: String, kind: String, value: String): String {
        if (value.isBlank() || value.startsWith("http://") || value.startsWith("https://")) return value
        cachedToServerPath[value]?.let { return it }
        val file = java.io.File(value.removePrefix("file://"))
        if (!file.isFile || file.length() <= 0L) return value
        val ext = file.extension.lowercase().ifBlank { "jpg" }
        val bytes = withContext(Dispatchers.IO) { file.readBytes() }
        val uploaded = runCatching {
            client.postBytesForJson<NameDto>(
                "/assistants/${enc(assistantId)}/asset/$kind?ext=${enc(ext)}",
                bytes,
            ).name
        }.getOrNull() ?: return value
        cacheAssetBytes(assistantId, kind, uploaded, bytes)
        return uploaded
    }

    // 拉取远端助手时将服务端资产路径同步缓存至 cacheDir/remote-assistant-assets/<nodeId>/ 供本地 Coil 直出。
    private suspend fun resolveAssetsForDisplay(assistant: Assistant): Assistant {
        if (assetCacheDir == null) return assistant
        val avatar = resolveIncomingAsset(assistant.id, "avatar", assistant.avatar)
        val background = resolveIncomingAsset(assistant.id, "background", assistant.background)
        return if (avatar == assistant.avatar && background == assistant.background) assistant
        else assistant.copy(avatar = avatar, background = background)
    }

    private suspend fun resolveIncomingAsset(assistantId: String, kind: String, serverPath: String): String {
        if (
            serverPath.isBlank() ||
            serverPath.startsWith("http://") ||
            serverPath.startsWith("https://") ||
            ('/' !in serverPath && '\\' !in serverPath)
        ) return serverPath
        val target = assetCacheFile(assistantId, kind, serverPath) ?: return serverPath
        if (target.isFile && target.length() > 0L) {
            cachedToServerPath[target.absolutePath] = serverPath
            return target.absolutePath
        }
        val bytes = client.getBytesOrNull("/assistants/${enc(assistantId)}/asset/$kind") ?: return serverPath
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
) : SessionRepository {
    private val mainSessionsFlow =
        remoteObservedFlow(stream, InvalidateScopes.SESSIONS) { client.get<List<ChatSession>>("/sessions") }
    private val byAssistantFlows = ConcurrentHashMap<String, RemoteCachedFlow<List<ChatSession>>>()

    override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> =
        byAssistantFlows.computeIfAbsent(assistantId) { id ->
            remoteObservedFlow(stream, InvalidateScopes.SESSIONS) {
                client.get("/sessions?assistantId=${enc(id)}")
            }
        }
    override fun observeMainSessions(): Flow<List<ChatSession>> = mainSessionsFlow
    override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> =
        remoteObservedFlow(stream, InvalidateScopes.SESSIONS) {
            client.get("/sessions?parentSessionId=${enc(parentSessionId)}")
        }
    override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> =
        client.get<IdListDto>("/assistants/${enc(assistantId)}/session-ids").ids
    override suspend fun mainSessionIds(): List<String> =
        client.get<List<ChatSession>>("/sessions").map { it.id }
    override suspend fun getById(id: String): ChatSession? = client.getOrNull("/sessions/${enc(id)}")
    override fun observeById(id: String): Flow<ChatSession?> =
        remoteObservedFlow(stream, InvalidateScopes.SESSIONS) { getById(id) }
    override suspend fun latestWithMessages(assistantId: String): ChatSession? =
        client.get<List<ChatSession>>("/sessions?assistantId=${enc(assistantId)}").firstOrNull()
    override suspend fun upsert(session: ChatSession) {
        client.put<ChatSession, ChatSession>("/sessions/${enc(session.id)}", session)
    }
    override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) {
        val existing = getById(sessionId) ?: return
        val next = transform(existing.config)
        if (next != existing.config) {
            client.put<SessionConfig, SessionConfig>("/sessions/${enc(sessionId)}/config", next)
        }
    }
    override suspend fun delete(id: String) {
        client.delete<BoolResponseDto>("/sessions/${enc(id)}")
    }
    override suspend fun delete(ids: List<String>) {
        client.post<IdListDto, BoolResponseDto>("/sessions/batch-delete", IdListDto(ids))
    }
    override suspend fun setPinned(id: String, pinned: Boolean) {
        client.patch<SetPinnedDto, BoolResponseDto>("/sessions/${enc(id)}/pinned", SetPinnedDto(pinned))
    }
    override suspend fun setPinned(ids: List<String>, pinned: Boolean) {
        client.post<BatchPinnedDto, BoolResponseDto>("/sessions/batch-pin", BatchPinnedDto(ids, pinned))
    }
    override suspend fun rename(id: String, title: String) {
        client.patch<RenameDto, BoolResponseDto>("/sessions/${enc(id)}/title", RenameDto(title))
    }
    override suspend fun touch(id: String) {
        client.postEmpty<BoolResponseDto>("/sessions/${enc(id)}/touch")
    }
    override suspend fun sweepOrphanChildren() = Unit
    override suspend fun sweepDerivedSessions(cutoff: Long): Int = 0
    override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) = Unit
}

internal class RemoteMessageRepository(
    private val client: RemoteHttpClient,
) : MessageRepository {
    override suspend fun getTimeline(sessionId: String): SessionTimeline =
        client.get("/sessions/${enc(sessionId)}/messages")
    override suspend fun getWindow(sessionId: String, request: TimelineWindowRequest): TimelineWindow =
        client.post("/sessions/${enc(sessionId)}/messages/window", request)
    override suspend fun hasAnyMessage(sessionId: String): Boolean =
        client.get<BoolResponseDto>("/sessions/${enc(sessionId)}/messages/exists").ok
    override suspend fun appendUser(
        sessionId: String,
        id: String,
        parts: List<ChatMessagePart>,
        parentId: String?,
        source: String,
    ): ChatMessage = client.post("/sessions/${enc(sessionId)}/messages/user", AppendUserDto(id, parts, parentId, source))
    override suspend fun setReceiptPlacement(receiptIds: List<String>, placement: ReceiptPlacement?) = Unit
    override suspend fun seedGreeting(sessionId: String, groupId: String, texts: List<String>, selectedIndex: Int, createdAt: Long): ChatMessage =
        throw UnsupportedOperationException("Remote greeting seeding is server-owned")
    override suspend fun appendAssistant(sessionId: String, id: String, parentId: String, parts: List<ChatMessagePart>, modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?, createdAt: Long, finishedAt: Long?): ChatMessage =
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
    override suspend fun isAttachmentReferenced(path: String): Boolean =
        client.post<AttachmentRefQueryDto, BoolResponseDto>("/messages/attachment-referenced", AttachmentRefQueryDto(path)).ok
}

internal class RemoteConfigRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
) : ConfigRepository {
    private val globalFlow = remoteObservedFlow(stream, InvalidateScopes.CONFIG) { global() }
    override fun observeGlobal(): Flow<SessionConfig> = globalFlow
    override suspend fun global(): SessionConfig = client.get("/config")
    override suspend fun updateGlobal(transform: (SessionConfig) -> SessionConfig) {
        val current = global()
        val next = transform(current)
        if (next != current) client.put<SessionConfig, SessionConfig>("/config", next)
    }
}

internal class RemoteSelectionStore(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
) : SelectionStore {
    private val cached = MutableStateFlow(StartupSnapshot())

    suspend fun prewarm() {
        runCatching { client.get<SelectionDto>("/selection") }.onSuccess { dto ->
            cached.value = StartupSnapshot(dto.modelId, dto.assistantId, dto.sessionId, dto.restoreLastSession)
        }
    }

    private val observed: Flow<StartupSnapshot> = remoteObservedFlow(stream, InvalidateScopes.SELECTION) {
        val dto = client.get<SelectionDto>("/selection")
        StartupSnapshot(dto.modelId, dto.assistantId, dto.sessionId, dto.restoreLastSession).also { cached.value = it }
    }

    override val modelId: Flow<String> = observed.map { it.modelId }.distinctUntilChanged()
    override val assistantId: Flow<String> = observed.map { it.assistantId }.distinctUntilChanged()
    override val sessionId: Flow<String> = observed.map { it.sessionId }.distinctUntilChanged()

    override suspend fun setModelId(id: String) {
        cached.value = cached.value.copy(modelId = id)
        client.put<SetSelectionDto, BoolResponseDto>("/selection", SetSelectionDto(modelId = id))
    }
    override suspend fun setAssistantId(id: String) {
        cached.value = cached.value.copy(assistantId = id)
        client.put<SetSelectionDto, BoolResponseDto>("/selection", SetSelectionDto(assistantId = id))
    }
    override suspend fun setSessionId(id: String) {
        cached.value = cached.value.copy(sessionId = id)
        client.put<SetSelectionDto, BoolResponseDto>("/selection", SetSelectionDto(sessionId = id))
    }
    override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) {
        cached.value = cached.value.copy(assistantId = assistantId, sessionId = sessionId)
        client.put<SetSelectionDto, BoolResponseDto>("/selection", SetSelectionDto(assistantId = assistantId, sessionId = sessionId))
    }
    override fun startupSnapshot(): StartupSnapshot = cached.value
    override fun syncStartupMirror(snapshot: StartupSnapshot) {
        cached.value = snapshot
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

internal fun enc(value: String): String = URLEncoder.encode(value, Charsets.UTF_8)
