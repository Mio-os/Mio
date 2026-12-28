package com.mine.mio.core.remote

import com.mine.mio.core.domain.coroutines.runSuspendCatching

import com.mine.mio.core.domain.repository.NetworkLogRepository
import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import com.mine.mio.core.domain.repository.ToolSettingsRepository
import com.mine.mio.core.domain.repository.WebSearchRepository
import com.mine.mio.core.domain.repository.WebSearchSettingsRepository
import com.mine.mio.core.domain.session.IndexedSessionEvent
import com.mine.mio.core.domain.session.SessionLogSource
import com.mine.mio.core.domain.tool.PluginRuntimeStatus
import com.mine.mio.core.domain.tool.PluginRuntimeStatusProvider
import com.mine.mio.core.model.NetworkLogEntry
import com.mine.mio.core.model.WebSearchConnection
import com.mine.mio.core.model.WebSearchQueryResult
import com.mine.mio.core.model.WebSearchService
import com.mine.mio.core.model.WebSearchSettings
import com.mine.mio.core.model.session.SessionEvent
import com.mine.mio.core.plugin.BrokenPlugin
import com.mine.mio.core.plugin.DevPlugin
import com.mine.mio.core.plugin.InstalledPlugin
import com.mine.mio.core.plugin.PluginException
import com.mine.mio.core.plugin.PluginManifest
import com.mine.mio.core.plugin.PluginRiskClassifier
import com.mine.mio.core.plugin.PluginStore
import com.mine.mio.core.plugin.StagedPlugin
import com.mine.mio.core.server.api.BoolResponseDto
import com.mine.mio.core.server.api.DevPluginDto
import com.mine.mio.core.server.api.IndexedSessionEventDto
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.McpLongTaskToggleDto
import com.mine.mio.core.server.api.McpOAuthTokenDto
import com.mine.mio.core.server.api.PluginConfigValueDto
import com.mine.mio.core.server.api.PluginInstallRequestDto
import com.mine.mio.core.server.api.PluginListResponseDto
import com.mine.mio.core.server.api.PluginRuntimeStatusDto
import com.mine.mio.core.server.api.PluginStageCleanupDto
import com.mine.mio.core.server.api.PluginToggleDto
import com.mine.mio.core.server.api.PluginUiInvokeRequestDto
import com.mine.mio.core.server.api.PluginUiInvokeResponseDto
import com.mine.mio.core.server.api.ServerEvent
import com.mine.mio.core.server.api.ServerProtocol
import com.mine.mio.core.server.api.SessionLogDetailRequestDto
import com.mine.mio.core.server.api.SessionLogPageRequestDto
import com.mine.mio.core.server.api.StagedPluginDto
import com.mine.mio.core.server.api.StringValueDto
import com.mine.mio.core.server.api.ToolDescriptionOverrideDto
import com.mine.mio.core.server.api.ToolSettingsDto
import com.mine.mio.core.server.api.WebSearchExecuteDto
import com.mine.mio.core.server.api.WebSearchSaveDto
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.readStreamBounded
import com.mine.mio.core.server.api.WebSearchToggleDto
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

internal class RemoteToolSettingsRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
) : ToolSettingsRepository {
    internal val snapshotFlow: RemoteCachedFlow<ToolSettingsDto> =
        remoteObservedFlow(stream, InvalidateScopes.TOOLS) { client.get("/tools/settings") }

    override val vercelGatewayApiKey: Flow<String> = snapshotFlow.map { it.vercelGatewayApiKey }
    override val hanimeCookie: Flow<String> = snapshotFlow.map { it.hanimeCookie }
    override val mcpLongTaskServerIds: Flow<Set<String>> = snapshotFlow.map { it.mcpLongTaskServerIds }
    override val mcpOAuthTokens: Flow<Map<String, String>> = snapshotFlow.map { it.mcpOAuthTokens }

    override suspend fun setVercelGatewayApiKey(apiKey: String) {
        client.put<StringValueDto, BoolResponseDto>("/tools/settings/vercel-key", StringValueDto(apiKey))
        snapshotFlow.refreshNow()
    }

    override suspend fun setHanimeCookie(cookie: String) {
        client.put<StringValueDto, BoolResponseDto>("/tools/settings/hanime-cookie", StringValueDto(cookie))
        snapshotFlow.refreshNow()
    }

    override suspend fun setMcpLongTask(serverId: String, enabled: Boolean) {
        client.put<McpLongTaskToggleDto, BoolResponseDto>("/tools/settings/mcp-long-task", McpLongTaskToggleDto(serverId, enabled))
        snapshotFlow.refreshNow()
    }

    override suspend fun setMcpOAuthToken(serverId: String, tokenJson: String?) {
        client.put<McpOAuthTokenDto, BoolResponseDto>("/tools/settings/mcp-oauth", McpOAuthTokenDto(serverId, tokenJson))
        snapshotFlow.refreshNow()
    }
}

internal class RemoteToolDescriptionRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
) : ToolDescriptionRepository {
    private val overridesFlow: RemoteCachedFlow<Map<String, String>> =
        remoteObservedFlow(stream, InvalidateScopes.TOOLS) { client.get("/tools/descriptions") }

    override val overrides: Flow<Map<String, String>> = overridesFlow

    override suspend fun setOverride(toolName: String, description: String) {
        client.put<ToolDescriptionOverrideDto, BoolResponseDto>(
            "/tools/descriptions",
            ToolDescriptionOverrideDto(toolName, description),
        )
        overridesFlow.refreshNow()
    }
}

internal class RemoteWebSearchSettingsRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
) : WebSearchSettingsRepository {
    private val settingsFlow: RemoteCachedFlow<WebSearchSettings> =
        remoteObservedFlow(stream, InvalidateScopes.WEB_SEARCH) { client.get("/web-search/settings") }

    override val settings: Flow<WebSearchSettings> = settingsFlow

    override suspend fun save(service: WebSearchService, creating: Boolean) {
        client.put<WebSearchSaveDto, BoolResponseDto>("/web-search/services", WebSearchSaveDto(service, creating))
        settingsFlow.refreshNow()
    }

    override suspend fun setServiceEnabled(id: String, enabled: Boolean) {
        client.patch<WebSearchToggleDto, BoolResponseDto>("/web-search/services/${enc(id)}/enabled", WebSearchToggleDto(enabled))
        settingsFlow.refreshNow()
    }

    override suspend fun remove(id: String) {
        client.delete<BoolResponseDto>("/web-search/services/${enc(id)}")
        settingsFlow.refreshNow()
    }
}

internal class RemoteWebSearchRepository(
    private val client: RemoteHttpClient,
) : WebSearchRepository {
    override suspend fun search(connection: WebSearchConnection, query: String, limit: Int): WebSearchQueryResult =
        client.post("/web-search/query", WebSearchExecuteDto(connection, query, limit))
}

internal class RemoteNetworkLogRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    private val scope: CoroutineScope,
) : NetworkLogRepository {
    private val entriesFlow: RemoteCachedFlow<List<NetworkLogEntry>> =
        remoteObservedFlow(stream, InvalidateScopes.NET_LOG) { client.get("/network-logs") }

    override val entries: Flow<List<NetworkLogEntry>> = entriesFlow

    override fun openRequestBody(id: String): InputStream =
        client.openGetStreamBlocking("/network-logs/${enc(id)}/request-body")

    override fun clear() {
        scope.launch {
            runSuspendCatching {
                client.delete<BoolResponseDto>("/network-logs")
                entriesFlow.refreshNow()
            }
        }
    }
}

internal class RemoteSessionLogSource(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    private val flowRegistry: RemoteFlowRegistry = RemoteFlowRegistry(stream),
) : SessionLogSource {
    override fun read(sessionId: String): List<SessionEvent> = runBlocking(Dispatchers.IO) {
        runSuspendCatching { client.get<List<SessionEvent>>("/session-logs/${enc(sessionId)}") }.getOrDefault(emptyList())
    }

    override fun observe(sessionId: String): Flow<List<IndexedSessionEvent>> =
        flowRegistry.getOrCreate("sessionLog:$sessionId", InvalidateScopes.MESSAGES) {
            client.get<List<IndexedSessionEventDto>>("/session-logs/${enc(sessionId)}/indexed").map { it.toDomain() }
        }

    override fun pageBefore(sessionId: String, before: IndexedSessionEvent?, limit: Int): List<IndexedSessionEvent> =
        runBlocking(Dispatchers.IO) {
            runSuspendCatching {
                client.post<SessionLogPageRequestDto, List<IndexedSessionEventDto>>(
                    "/session-logs/${enc(sessionId)}/page-before",
                    SessionLogPageRequestDto(before?.toDto(), limit),
                ).map { it.toDomain() }
            }.getOrDefault(emptyList())
        }

    override fun detail(sessionId: String, entry: IndexedSessionEvent): SessionEvent? =
        runBlocking(Dispatchers.IO) {
            runSuspendCatching {
                client.post<SessionLogDetailRequestDto, SessionEvent>(
                    "/session-logs/${enc(sessionId)}/detail",
                    SessionLogDetailRequestDto(entry.toDto()),
                )
            }.getOrNull()
        }

    override fun promptSnapshot(hash: String): String? = runBlocking(Dispatchers.IO) {
        runSuspendCatching { client.getOrNull<StringValueDto>("/session-logs/snapshots/${enc(hash)}")?.value }.getOrNull()
    }

    private fun IndexedSessionEvent.toDto(): IndexedSessionEventDto =
        IndexedSessionEventDto(event = event, segment = segment, offset = offset, bytes = bytes)

    private fun IndexedSessionEventDto.toDomain(): IndexedSessionEvent =
        IndexedSessionEvent(event = event, segment = segment, offset = offset, bytes = bytes)
}

internal class RemotePluginStore(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    private val uiCacheDir: File,
    private val scope: CoroutineScope,
) : PluginStore {
    private val _plugins = MutableStateFlow<List<InstalledPlugin>>(emptyList())
    override val plugins: StateFlow<List<InstalledPlugin>> = _plugins.asStateFlow()

    private val _brokenPlugins = MutableStateFlow<List<BrokenPlugin>>(emptyList())
    override val brokenPlugins: StateFlow<List<BrokenPlugin>> = _brokenPlugins.asStateFlow()

    private val refreshSignal = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)

    init {
        scope.launch {
            refreshSignal.trySend(Unit)
            for (ignored in refreshSignal) {
                refreshNow()
            }
        }
        scope.launch {
            stream.events.collect { env ->
                val inv = env.event as? ServerEvent.Invalidate ?: return@collect
                if (inv.scope == InvalidateScopes.PLUGINS || inv.scope == InvalidateScopes.ALL) {
                    refreshSignal.trySend(Unit)
                }
            }
        }
    }

    suspend fun refreshNow() {
        com.mine.mio.core.domain.coroutines.runSuspendCatching {
            val dto: PluginListResponseDto = client.get("/plugins")
            val parsed = mutableListOf<InstalledPlugin>()
            val broken = dto.broken.mapTo(mutableListOf()) { b ->
                BrokenPlugin(id = b.id, dir = File(b.dirPath), reason = b.reason)
            }
            for (p in dto.plugins) {
                val manifest = runCatching {
                    ServerProtocol.json.decodeFromString(PluginManifest.serializer(), p.manifestJson)
                }.onFailure { err ->
                    com.mine.mio.core.model.log.MineLog.w(
                        "RemotePluginStore",
                        "解析远端插件清单失败 (${p.dirPath}): ${err.message}",
                    )
                    broken += BrokenPlugin(
                        id = File(p.dirPath).name.ifBlank { "unknown" },
                        dir = File(p.dirPath),
                        reason = err.message ?: "清单格式无效",
                    )
                }.getOrNull() ?: continue
                parsed += InstalledPlugin(
                    manifest = manifest,
                    script = p.script,
                    enabled = p.enabled,
                    dir = File(p.dirPath),
                    skillNames = p.skillNames,
                    uiEnabled = p.uiEnabled,
                )
            }
            _plugins.value = parsed
            _brokenPlugins.value = broken
        }.onFailure { err ->
            com.mine.mio.core.model.log.MineLog.w(
                "RemotePluginStore",
                "刷新远端插件列表失败: ${err.javaClass.simpleName}: ${err.message}",
            )
        }
    }

    override suspend fun configValues(pluginId: String): Map<String, String> =
        com.mine.mio.core.domain.coroutines.runSuspendCatching {
            client.get<Map<String, String>>("/plugins/${enc(pluginId)}/config")
        }.getOrDefault(emptyMap())

    override suspend fun setConfigValue(pluginId: String, key: String, value: String) {
        client.put<PluginConfigValueDto, BoolResponseDto>(
            "/plugins/${enc(pluginId)}/config/${enc(key)}",
            PluginConfigValueDto(value),
        )
        refreshNow()
    }

    override suspend fun stageFromZip(zipBytes: ByteArray): StagedPlugin = try {
        val dto: StagedPluginDto = client.postBytesForJson("/plugins/stage-zip", zipBytes)
        val manifest = ServerProtocol.json.decodeFromString(PluginManifest.serializer(), dto.manifestJson)
        val localRisk = PluginRiskClassifier.classify(manifest)
        val mergedRisk = dto.risk?.let { remote ->
            PluginRiskClassifier.mergeWithRemote(
                local = localRisk,
                remoteTierWire = remote.tier,
                remoteRequiresSecondConfirm = remote.requiresSecondConfirm,
                remoteWarnings = remote.warnings,
            )
        } ?: localRisk
        StagedPlugin(
            manifest = manifest,
            stagingDir = File(dto.stagingPath),
            keepSource = dto.keepSource,
            skillNames = dto.skillNames,
            risk = mergedRisk,
        )
    } catch (e: RemoteApiException) {
        throw PluginException(e.message)
    }

    override suspend fun scanDevPlugins(): List<DevPlugin> =
        com.mine.mio.core.domain.coroutines.runSuspendCatching {
            client.get<List<DevPluginDto>>("/plugins/dev").mapNotNull { d ->
                val manifest = runCatching {
                    ServerProtocol.json.decodeFromString(PluginManifest.serializer(), d.manifestJson)
                }.onFailure { err ->
                    MineLog.w("RemotePluginStore", "解析开发插件清单失败 (${d.dirPath}): ${err.message}")
                }.getOrNull() ?: return@mapNotNull null
                DevPlugin(
                    manifest = manifest,
                    dir = File(d.dirPath),
                    envName = d.envName,
                    skillNames = d.skillNames,
                )
            }
        }.getOrDefault(emptyList())

    override suspend fun installFrom(
        stagingDir: File,
        existingToolNames: Set<String>,
        removeSource: Boolean,
        confirmHighRisk: Boolean,
    ): PluginManifest =
        try {
            val res: StringValueDto = client.post(
                "/plugins/install",
                PluginInstallRequestDto(
                    stagingPath = stagingDir.path,
                    existingToolNames = existingToolNames,
                    removeSource = removeSource,
                    confirmHighRisk = confirmHighRisk,
                ),
            )
            refreshNow()
            ServerProtocol.json.decodeFromString(PluginManifest.serializer(), res.value.orEmpty())
        } catch (e: RemoteApiException) {
            throw PluginException(e.message)
        }

    override fun cancelStaged(staged: StagedPlugin) {
        if (staged.keepSource) return
        scope.launch {
            com.mine.mio.core.domain.coroutines.runSuspendCatching {
                client.post<PluginStageCleanupDto, BoolResponseDto>(
                    "/plugins/stage/cancel",
                    PluginStageCleanupDto(staged.stagingDir.path),
                )
            }
        }
    }

    override suspend fun setEnabled(id: String, enabled: Boolean) {
        client.patch<PluginToggleDto, BoolResponseDto>("/plugins/${enc(id)}/enabled", PluginToggleDto(enabled))
        refreshNow()
    }

    override suspend fun setUiEnabled(id: String, enabled: Boolean) {
        client.patch<PluginToggleDto, BoolResponseDto>("/plugins/${enc(id)}/ui-enabled", PluginToggleDto(enabled))
        refreshNow()
    }

    override suspend fun uninstall(id: String) {
        client.delete<BoolResponseDto>("/plugins/${enc(id)}")
        refreshNow()
    }

    override fun resolveUiAsset(pluginId: String, relativePath: String): File? {
        val target = resolveSafeUiCacheTarget(uiCacheDir, pluginId, relativePath) ?: return null
        val clean = relativePath.trim().replace('\\', '/').trimStart('/')
        val bytes = runCatching {
            client.openGetStreamBlocking("/plugins/${enc(pluginId)}/ui-asset?path=${enc(clean)}").use {
                readStreamBounded(it, maxBytes = MAX_PLUGIN_UI_ASSET_BYTES, label = "插件界面资源")
            }
        }.getOrNull() ?: return null
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.${System.nanoTime()}.tmp")
        return try {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            target
        } catch (t: Throwable) {
            tmp.delete()
            MineLog.w("RemotePluginHost", "缓存插件界面资源失败（$pluginId/$clean）：${t.message}")
            null
        }
    }

    internal companion object {
        internal const val MAX_PLUGIN_UI_ASSET_BYTES = 16 * 1024 * 1024

        internal fun resolveSafeUiCacheTarget(uiCacheDir: File, pluginId: String, relativePath: String): File? {
            val safeId = pluginId.trim()
            if (safeId.isEmpty() || safeId.length > 128 || !safeId.matches(Regex("[A-Za-z0-9._-]+")) ||
                safeId == "." || safeId == ".." || safeId.contains("..")
            ) return null
            val clean = relativePath.trim().replace('\\', '/').trimStart('/')
            if (clean.isEmpty() || clean.contains('\u0000') || clean.contains(':')) return null
            val segments = clean.split('/')
            if (segments.any { it.isEmpty() || it == "." || it == ".." }) return null
            val rootCanon = uiCacheDir.canonicalFile
            val pluginRoot = File(rootCanon, safeId).canonicalFile
            val rootPrefix = if (rootCanon.path.endsWith(File.separator)) rootCanon.path else "${rootCanon.path}${File.separator}"
            if (!pluginRoot.path.startsWith(rootPrefix)) return null
            val target = File(pluginRoot, clean).canonicalFile
            val pluginPrefix = if (pluginRoot.path.endsWith(File.separator)) pluginRoot.path else "${pluginRoot.path}${File.separator}"
            if (!target.path.startsWith(pluginPrefix)) return null
            return target
        }
    }

    override suspend fun invokeUiAction(pluginId: String, fn: String, args: JsonObject): JsonElement =
        try {
            client.post<PluginUiInvokeRequestDto, PluginUiInvokeResponseDto>(
                "/plugins/${enc(pluginId)}/ui-action/${enc(fn)}",
                PluginUiInvokeRequestDto(args),
            ).result
        } catch (e: RemoteApiException) {
            throw PluginException(e.message)
        }
}

internal class RemotePluginRuntimeStatusProvider(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    private val scope: CoroutineScope,
) : PluginRuntimeStatusProvider {
    private val _statuses = MutableStateFlow<Map<String, PluginRuntimeStatus>>(emptyMap())
    override val statuses: StateFlow<Map<String, PluginRuntimeStatus>> = _statuses.asStateFlow()

    private val refreshSignal = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)

    init {
        scope.launch {
            refreshSignal.trySend(Unit)
            for (ignored in refreshSignal) {
                refreshNow()
            }
        }
        scope.launch {
            stream.events.collect { env ->
                val inv = env.event as? ServerEvent.Invalidate ?: return@collect
                if (inv.scope == InvalidateScopes.PLUGINS || inv.scope == InvalidateScopes.ALL) {
                    refreshSignal.trySend(Unit)
                }
            }
        }
    }

    suspend fun refreshNow() {
        com.mine.mio.core.domain.coroutines.runSuspendCatching {
            val raw: Map<String, PluginRuntimeStatusDto> = client.get("/plugins/runtime-status")
            _statuses.value = raw.mapValues { (_, dto) ->
                PluginRuntimeStatus(
                    pluginId = dto.pluginId,
                    state = PluginRuntimeStatus.State.entries.firstOrNull {
                        it.name.equals(dto.state.trim(), ignoreCase = true)
                    } ?: PluginRuntimeStatus.State.IDLE,
                    detail = dto.detail,
                    lastActivityAt = dto.lastActivityAt,
                )
            }
        }.onFailure { err ->
            com.mine.mio.core.model.log.MineLog.w(
                "RemotePluginRuntimeStatus",
                "刷新插件运行态失败: ${err.javaClass.simpleName}: ${err.message}",
            )
        }
    }
}
