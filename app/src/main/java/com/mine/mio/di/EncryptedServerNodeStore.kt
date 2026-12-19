package com.mine.mio.di

import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.remote.ActiveServerState
import com.mine.mio.core.domain.remote.ActiveServerStatus
import com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID
import com.mine.mio.core.domain.remote.RemoteProbeSummary
import com.mine.mio.core.domain.remote.RemoteServerNode
import com.mine.mio.core.domain.remote.RemoteServerNodeDraft
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.model.readStreamBounded
import com.mine.mio.core.model.validateHttpUrl
import com.mine.mio.core.remote.ActiveBackendState
import com.mine.mio.core.remote.BackendRouter
import com.mine.mio.core.remote.BackendStatus
import com.mine.mio.core.remote.ServerNodeStore
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import com.mine.mio.core.server.api.ServerNodeProfile
import com.mine.mio.core.server.api.ServerProtocol
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
private data class StoredNodeFile(
    val activeNodeId: String = LOCAL_NODE_ID,
    val nodes: List<StoredNodeItem> = emptyList(),
)

@Serializable
private data class StoredNodeItem(
    val id: String,
    val name: String,
    val baseUrl: String,
    val encryptedToken: String = "",
    val lastNodeId: String = "",
    val lastOsName: String = "",
    val lastCapabilities: Set<String> = emptySet(),
)

internal class EncryptedFileServerNodeStore(
    private val file: File,
    private val cipher: ApiKeyCipher,
) : ServerNodeStore {
    private val mutex = Mutex()
    private val _nodes = MutableStateFlow<List<ServerNodeProfile>>(emptyList())
    override val nodes: StateFlow<List<ServerNodeProfile>> = _nodes.asStateFlow()

    private val _activeNodeId = MutableStateFlow(LOCAL_NODE_ID)
    override val activeNodeId: StateFlow<String> = _activeNodeId.asStateFlow()

    init {
        loadFromDisk()
    }

    private fun loadFromDisk() {
        if (!file.isFile) return
        val stored = runCatching {
            val raw = file.inputStream().use { input ->
                String(readStreamBounded(input, MAX_NODE_FILE_BYTES, "节点配置文件"), Charsets.UTF_8)
            }
            ServerProtocol.json.decodeFromString<StoredNodeFile>(raw)
        }.getOrNull() ?: return
        _activeNodeId.value = stored.activeNodeId.ifBlank { LOCAL_NODE_ID }
        _nodes.value = stored.nodes.map { item ->
            ServerNodeProfile(
                id = item.id,
                name = item.name,
                baseUrl = item.baseUrl,
                token = if (item.encryptedToken.isBlank()) "" else runCatching { cipher.decrypt(item.encryptedToken) }.getOrDefault(""),
                lastNodeId = item.lastNodeId,
                lastOsName = item.lastOsName,
                lastCapabilities = item.lastCapabilities,
            )
        }
    }

    override suspend fun upsert(profile: ServerNodeProfile) = mutex.withLock {
        if (profile.isLocal) return@withLock
        val list = _nodes.value.toMutableList()
        val idx = list.indexOfFirst { it.id == profile.id }
        if (idx >= 0) list[idx] = profile else list += profile
        persistLocked(activeNodeId = _activeNodeId.value, nodes = list)
        _nodes.value = list
    }

    override suspend fun delete(id: String) = mutex.withLock {
        if (id == LOCAL_NODE_ID) return@withLock
        val nextNodes = _nodes.value.filterNot { it.id == id }
        val nextActive = if (_activeNodeId.value == id) LOCAL_NODE_ID else _activeNodeId.value
        persistLocked(activeNodeId = nextActive, nodes = nextNodes)
        _nodes.value = nextNodes
        _activeNodeId.value = nextActive
    }

    override suspend fun setActiveNodeId(id: String) = mutex.withLock {
        val nextActive = id.ifBlank { LOCAL_NODE_ID }
        persistLocked(activeNodeId = nextActive, nodes = _nodes.value)
        _activeNodeId.value = nextActive
    }

    private suspend fun persistLocked(
        activeNodeId: String,
        nodes: List<ServerNodeProfile>,
    ): Unit = withContext(Dispatchers.IO) {
        val payload = StoredNodeFile(
            activeNodeId = activeNodeId,
            nodes = nodes.map { p ->
                StoredNodeItem(
                    id = p.id,
                    name = p.name,
                    baseUrl = p.baseUrl,
                    encryptedToken = if (p.token.isBlank()) "" else cipher.encrypt(p.token),
                    lastNodeId = p.lastNodeId,
                    lastOsName = p.lastOsName,
                    lastCapabilities = p.lastCapabilities,
                )
            },
        )
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp-${UUID.randomUUID()}")
        try {
            FileOutputStream(tmp).use { fos ->
                fos.write(ServerProtocol.json.encodeToString(payload).toByteArray(Charsets.UTF_8))
                fos.fd.sync()
            }
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: Throwable) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    companion object {
        private const val MAX_NODE_FILE_BYTES = 4 * 1024 * 1024
    }
}

internal class ServerNodesControllerImpl(
    private val router: BackendRouter,
    private val storageLayout: com.mine.mio.core.domain.remote.NodeStorageLayout? = null,
    private val cacheRegistry: com.mine.mio.core.domain.remote.NodeCacheRegistry? = null,
) : ServerNodesController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val nodes: StateFlow<List<RemoteServerNode>> = router.nodeStore.nodes
        .map { list ->
            list.map { p ->
                RemoteServerNode(
                    id = p.id,
                    name = p.name,
                    baseUrl = p.baseUrl,
                    hasToken = p.token.isNotBlank(),
                    lastOsName = p.lastOsName,
                    lastCapabilities = p.lastCapabilities,
                )
            }
        }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    override val activeState: StateFlow<ActiveServerState> = router.state
        .map { it.toDomainState() }
        .stateIn(scope, SharingStarted.Eagerly, router.state.value.toDomainState())

    override suspend fun probe(draft: RemoteServerNodeDraft): Result<RemoteProbeSummary> {
        val urlErr = validateHttpUrl(draft.baseUrl, "节点地址")
        if (urlErr != null) {
            return Result.failure(IllegalArgumentException(urlErr))
        }
        val profile = resolveDraftProfile(draft)
        return router.probe(profile).map { info ->
            RemoteProbeSummary(
                nodeId = info.nodeId,
                name = info.name,
                osName = info.osName,
                arch = info.arch,
                capabilities = info.capabilities,
            )
        }
    }

    override suspend fun saveNode(draft: RemoteServerNodeDraft): Result<RemoteServerNode> = runSuspendCatching {
        val urlErr = validateHttpUrl(draft.baseUrl, "节点地址")
        require(urlErr == null) { urlErr ?: "节点地址格式无效" }
        val profile = resolveDraftProfile(draft)
        router.nodeStore.upsert(profile)
        RemoteServerNode(
            id = profile.id,
            name = profile.name,
            baseUrl = profile.baseUrl,
            hasToken = profile.token.isNotBlank(),
            lastOsName = profile.lastOsName,
            lastCapabilities = profile.lastCapabilities,
        )
    }

    override suspend fun deleteNode(id: String): Result<Unit> = runSuspendCatching {
        if (router.state.value.profile.id == id) {
            router.switchToLocal()
        }
        router.nodeStore.delete(id)
        storageLayout?.purgeNode(id)
        cacheRegistry?.notifyNodeDeleted(id)
    }

    override suspend fun switchToLocal(): Result<ActiveServerState> =
        router.switchToLocal().map { it.toDomainState() }

    override suspend fun switchToNode(id: String): Result<ActiveServerState> {
        if (id == LOCAL_SERVER_NODE_ID) return switchToLocal()
        val profile = router.nodeStore.nodes.value.firstOrNull { it.id == id }
            ?: return Result.failure(IllegalArgumentException("未找到该服务器节点"))
        return router.switchToRemote(profile).map { it.toDomainState() }
    }

    private fun resolveDraftProfile(draft: RemoteServerNodeDraft): ServerNodeProfile {
        val existing = draft.id?.let { id -> router.nodeStore.nodes.value.firstOrNull { it.id == id } }
        val resolvedToken = if (draft.keepExistingToken && draft.token.isBlank()) {
            existing?.token.orEmpty()
        } else {
            draft.token.trim()
        }
        val normalizedUrl = draft.baseUrl.trim().trimEnd('/')
        val resolvedName = draft.name.trim().ifBlank { normalizedUrl.removePrefix("https://").removePrefix("http://") }
        return ServerNodeProfile(
            id = existing?.id ?: draft.id?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
            name = resolvedName,
            baseUrl = normalizedUrl,
            token = resolvedToken,
            lastNodeId = existing?.lastNodeId.orEmpty(),
            lastOsName = existing?.lastOsName.orEmpty(),
            lastCapabilities = existing?.lastCapabilities.orEmpty(),
        )
    }

    private fun ActiveBackendState.toDomainState(): ActiveServerState = ActiveServerState(
        activeNodeId = profile.id,
        activeNodeName = profile.name,
        activeBaseUrl = profile.baseUrl,
        status = when (status) {
            BackendStatus.LOCAL -> ActiveServerStatus.LOCAL
            BackendStatus.CONNECTING -> ActiveServerStatus.CONNECTING
            BackendStatus.CONNECTED -> ActiveServerStatus.CONNECTED
            BackendStatus.ERROR -> ActiveServerStatus.ERROR
        },
        remoteOsName = remoteInfo?.osName ?: profile.lastOsName,
        capabilities = remoteInfo?.capabilities ?: profile.lastCapabilities,
        sandboxBackend = remoteInfo?.sandboxBackend,
        sandboxReady = remoteInfo?.sandboxReady == true,
        errorMessage = errorMessage,
    )
}
