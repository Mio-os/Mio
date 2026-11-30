package com.mine.mio.core.remote

import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.repository.DataBackupRepository
import com.mine.mio.core.domain.repository.LinuxEnvRepository
import com.mine.mio.core.domain.repository.NetworkLogRepository
import com.mine.mio.core.domain.repository.OrphanCategory
import com.mine.mio.core.domain.repository.OrphanCleanResult
import com.mine.mio.core.domain.repository.OrphanScanReport
import com.mine.mio.core.domain.repository.RemoteModelRepository
import com.mine.mio.core.domain.repository.StorageCleanerRepository
import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import com.mine.mio.core.domain.repository.ToolSettingsRepository
import com.mine.mio.core.domain.repository.WebSearchRepository
import com.mine.mio.core.domain.repository.WebSearchSettingsRepository
import com.mine.mio.core.domain.session.IndexedSessionEvent
import com.mine.mio.core.domain.session.SessionLogSource
import com.mine.mio.core.domain.tool.PluginRuntimeStatus
import com.mine.mio.core.domain.tool.PluginRuntimeStatusProvider
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.DataBackupEstimate
import com.mine.mio.core.model.DataBackupInspection
import com.mine.mio.core.model.DataBackupPeek
import com.mine.mio.core.model.DataBackupProgress
import com.mine.mio.core.model.DataBackupResult
import com.mine.mio.core.model.LinuxEnvStatus
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.NetworkLogEntry
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.RootfsImageInfo
import com.mine.mio.core.model.WebSearchConnection
import com.mine.mio.core.model.WebSearchQueryResult
import com.mine.mio.core.model.WebSearchService
import com.mine.mio.core.model.WebSearchSettings
import com.mine.mio.core.model.session.SessionEvent
import com.mine.mio.core.plugin.BrokenPlugin
import com.mine.mio.core.plugin.DevPlugin
import com.mine.mio.core.plugin.InstalledPlugin
import com.mine.mio.core.plugin.PluginManifest
import com.mine.mio.core.plugin.PluginStore
import com.mine.mio.core.plugin.StagedPlugin
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

@OptIn(ExperimentalCoroutinesApi::class)
class SwitchableRemoteModelRepository(private val router: BackendRouter) : RemoteModelRepository {
    private val cur get() = router.current.remoteModels
    override suspend fun listModels(provider: Provider, forceRefresh: Boolean): List<ModelInfo> =
        cur.listModels(provider, forceRefresh)
}

@OptIn(ExperimentalCoroutinesApi::class)
class SwitchableChatStreamRepository(private val router: BackendRouter) : ChatStreamRepository {
    override fun stream(request: ChatStreamRequest): Flow<ChatStreamEvent> =
        router.current.chatStream.stream(request)
}

@OptIn(ExperimentalCoroutinesApi::class)
class SwitchableLinuxEnvRepository(private val router: BackendRouter) : LinuxEnvRepository {
    private val cur get() = router.current.linuxEnv
    override val defaultContainerUrl: String get() = cur.defaultContainerUrl
    override val status: Flow<Map<String, LinuxEnvStatus>> = router.activeBackend.flatMapLatest { it.linuxEnv.status }
    override val installFailures: Flow<Map<String, String>> = router.activeBackend.flatMapLatest { it.linuxEnv.installFailures }
    override suspend fun install(envId: String, url: String): String? = cur.install(envId, url)
    override fun startInstall(envId: String, url: String): Boolean = cur.startInstall(envId, url)
    override fun clearInstallFailure(envId: String) = cur.clearInstallFailure(envId)
    override suspend fun reinstall(envId: String, url: String): String? = cur.reinstall(envId, url)
    override suspend fun uninstall(envId: String): String? = cur.uninstall(envId)
    override suspend fun imageInfo(envId: String): RootfsImageInfo? = cur.imageInfo(envId)
    override fun statusOf(envId: String): LinuxEnvStatus = cur.statusOf(envId)
    override fun containerPath(envId: String): String = cur.containerPath(envId)
}

class SwitchableDataBackupRepository(private val router: BackendRouter) : DataBackupRepository {
    private val cur get() = router.current.dataBackup
    override suspend fun estimate(): DataBackupEstimate = cur.estimate()
    override suspend fun peek(input: InputStream): DataBackupPeek = cur.peek(input)
    override suspend fun inspect(input: InputStream, passphrase: String?): DataBackupInspection = cur.inspect(input, passphrase)
    override suspend fun exportTo(output: OutputStream, passphrase: String?, onProgress: (DataBackupProgress) -> Unit): DataBackupResult =
        cur.exportTo(output, passphrase, onProgress)
    override suspend fun importFrom(input: InputStream, passphrase: String?, onProgress: (DataBackupProgress) -> Unit): DataBackupResult =
        cur.importFrom(input, passphrase, onProgress)
    override fun cancel() = cur.cancel()
}

class SwitchableStorageCleanerRepository(private val router: BackendRouter) : StorageCleanerRepository {
    private val cur get() = router.current.storageCleaner
    override suspend fun scanOrphans(): OrphanScanReport = cur.scanOrphans()
    override suspend fun cleanOrphans(categories: Set<OrphanCategory>): OrphanCleanResult = cur.cleanOrphans(categories)
}

class SwitchableAttachmentRepository(private val router: BackendRouter) : AttachmentRepository {
    private val cur get() = router.current.attachments
    override suspend fun retainExistingImages() = cur.retainExistingImages()
    override suspend fun sweepOrphans(keepYoungerThanMs: Long): Int = cur.sweepOrphans(keepYoungerThanMs)
    override suspend fun storeDocument(fileName: String, input: InputStream) = cur.storeDocument(fileName, input)
    override suspend fun listDocuments() = cur.listDocuments()
}

@OptIn(ExperimentalCoroutinesApi::class)
class SwitchableToolSettingsRepository(private val router: BackendRouter) : ToolSettingsRepository {
    private val cur get() = router.current.toolSettings
    override val vercelGatewayApiKey: Flow<String> = router.activeBackend.flatMapLatest { it.toolSettings.vercelGatewayApiKey }
    override val hanimeCookie: Flow<String> = router.activeBackend.flatMapLatest { it.toolSettings.hanimeCookie }
    override val mcpLongTaskServerIds: Flow<Set<String>> = router.activeBackend.flatMapLatest { it.toolSettings.mcpLongTaskServerIds }
    override val mcpOAuthTokens: Flow<Map<String, String>> = router.activeBackend.flatMapLatest { it.toolSettings.mcpOAuthTokens }
    override suspend fun setVercelGatewayApiKey(apiKey: String) = cur.setVercelGatewayApiKey(apiKey)
    override suspend fun setHanimeCookie(cookie: String) = cur.setHanimeCookie(cookie)
    override suspend fun setMcpLongTask(serverId: String, enabled: Boolean) = cur.setMcpLongTask(serverId, enabled)
    override suspend fun setMcpOAuthToken(serverId: String, tokenJson: String?) = cur.setMcpOAuthToken(serverId, tokenJson)
}

@OptIn(ExperimentalCoroutinesApi::class)
class SwitchableToolDescriptionRepository(private val router: BackendRouter) : ToolDescriptionRepository {
    private val cur get() = router.current.toolDescriptions
    override val overrides: Flow<Map<String, String>> = router.activeBackend.flatMapLatest { it.toolDescriptions.overrides }
    override suspend fun setOverride(toolName: String, description: String) = cur.setOverride(toolName, description)
}

@OptIn(ExperimentalCoroutinesApi::class)
class SwitchableWebSearchSettingsRepository(private val router: BackendRouter) : WebSearchSettingsRepository {
    private val cur get() = router.current.webSearchSettings
    override val settings: Flow<WebSearchSettings> = router.activeBackend.flatMapLatest { it.webSearchSettings.settings }
    override suspend fun save(service: WebSearchService, creating: Boolean) = cur.save(service, creating)
    override suspend fun setServiceEnabled(id: String, enabled: Boolean) = cur.setServiceEnabled(id, enabled)
    override suspend fun remove(id: String) = cur.remove(id)
}

class SwitchableWebSearchRepository(private val router: BackendRouter) : WebSearchRepository {
    override suspend fun search(connection: WebSearchConnection, query: String, limit: Int): WebSearchQueryResult =
        router.current.webSearch.search(connection, query, limit)
}

@OptIn(ExperimentalCoroutinesApi::class)
class SwitchableNetworkLogRepository(private val router: BackendRouter) : NetworkLogRepository {
    private val cur get() = router.current.networkLogs
    override val entries: Flow<List<NetworkLogEntry>> = router.activeBackend.flatMapLatest { it.networkLogs.entries }
    override fun openRequestBody(id: String): InputStream = cur.openRequestBody(id)
    override fun clear() = cur.clear()
}

@OptIn(ExperimentalCoroutinesApi::class)
class SwitchableSessionLogSource(private val router: BackendRouter) : SessionLogSource {
    private val cur get() = router.current.sessionLogs
    override fun read(sessionId: String): List<SessionEvent> = cur.read(sessionId)
    override fun observe(sessionId: String): Flow<List<IndexedSessionEvent>> =
        router.activeBackend.flatMapLatest { it.sessionLogs.observe(sessionId) }
    override fun pageBefore(sessionId: String, before: IndexedSessionEvent?, limit: Int): List<IndexedSessionEvent> =
        cur.pageBefore(sessionId, before, limit)
    override fun detail(sessionId: String, entry: IndexedSessionEvent): SessionEvent? = cur.detail(sessionId, entry)
    override fun promptSnapshot(hash: String): String? = cur.promptSnapshot(hash)
}

@OptIn(ExperimentalCoroutinesApi::class)
class SwitchablePluginStore(private val router: BackendRouter) : PluginStore {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cur get() = router.current.plugins

    override val plugins: StateFlow<List<InstalledPlugin>> =
        router.activeBackend.flatMapLatest { it.plugins.plugins }
            .stateIn(scope, SharingStarted.Eagerly, emptyList())

    override val brokenPlugins: StateFlow<List<BrokenPlugin>> =
        router.activeBackend.flatMapLatest { it.plugins.brokenPlugins }
            .stateIn(scope, SharingStarted.Eagerly, emptyList())

    override suspend fun configValues(pluginId: String): Map<String, String> = cur.configValues(pluginId)
    override suspend fun setConfigValue(pluginId: String, key: String, value: String) = cur.setConfigValue(pluginId, key, value)
    override suspend fun stageFromZip(zipBytes: ByteArray): StagedPlugin = cur.stageFromZip(zipBytes)
    override suspend fun scanDevPlugins(): List<DevPlugin> = cur.scanDevPlugins()
    override suspend fun installFrom(stagingDir: File, existingToolNames: Set<String>, removeSource: Boolean): PluginManifest =
        cur.installFrom(stagingDir, existingToolNames, removeSource)
    override fun cancelStaged(staged: StagedPlugin) = cur.cancelStaged(staged)
    override suspend fun setEnabled(id: String, enabled: Boolean) = cur.setEnabled(id, enabled)
    override suspend fun setUiEnabled(id: String, enabled: Boolean) = cur.setUiEnabled(id, enabled)
    override suspend fun uninstall(id: String) = cur.uninstall(id)
    override fun resolveUiAsset(pluginId: String, relativePath: String): File? = cur.resolveUiAsset(pluginId, relativePath)
    override suspend fun invokeUiAction(pluginId: String, fn: String, args: JsonObject): JsonElement =
        cur.invokeUiAction(pluginId, fn, args)
}

@OptIn(ExperimentalCoroutinesApi::class)
class SwitchablePluginRuntimeStatusProvider(private val router: BackendRouter) : PluginRuntimeStatusProvider {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val statuses: StateFlow<Map<String, PluginRuntimeStatus>> =
        router.activeBackend.flatMapLatest { it.pluginRuntimeStatus.statuses }
            .stateIn(scope, SharingStarted.Eagerly, emptyMap())
}
