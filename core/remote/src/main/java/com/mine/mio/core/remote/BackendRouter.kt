package com.mine.mio.core.remote

import com.mine.mio.core.domain.remote.NodeCacheRegistry
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import com.mine.mio.core.server.api.ServerInfoResponse
import com.mine.mio.core.server.api.ServerNodeProfile
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient

interface ServerNodeStore {
    val nodes: StateFlow<List<ServerNodeProfile>>
    val activeNodeId: StateFlow<String>
    suspend fun upsert(profile: ServerNodeProfile)
    suspend fun delete(id: String)
    suspend fun setActiveNodeId(id: String)
}

class InMemoryServerNodeStore(
    initialNodes: List<ServerNodeProfile> = emptyList(),
) : ServerNodeStore {
    private val _nodes = MutableStateFlow(initialNodes)
    override val nodes: StateFlow<List<ServerNodeProfile>> = _nodes.asStateFlow()

    private val _activeNodeId = MutableStateFlow(LOCAL_NODE_ID)
    override val activeNodeId: StateFlow<String> = _activeNodeId.asStateFlow()

    override suspend fun upsert(profile: ServerNodeProfile) {
        if (profile.isLocal) return
        val cur = _nodes.value.toMutableList()
        val idx = cur.indexOfFirst { it.id == profile.id }
        if (idx >= 0) cur[idx] = profile else cur += profile
        _nodes.value = cur
    }

    override suspend fun delete(id: String) {
        if (id == LOCAL_NODE_ID) return
        _nodes.value = _nodes.value.filterNot { it.id == id }
        if (_activeNodeId.value == id) _activeNodeId.value = LOCAL_NODE_ID
    }

    override suspend fun setActiveNodeId(id: String) {
        _activeNodeId.value = id.ifBlank { LOCAL_NODE_ID }
    }
}

enum class BackendStatus { LOCAL, CONNECTING, CONNECTED, ERROR }

data class ActiveBackendState(
    val profile: ServerNodeProfile = LOCAL_NODE_PROFILE,
    val status: BackendStatus = BackendStatus.LOCAL,
    val remoteInfo: ServerInfoResponse? = null,
    val errorMessage: String? = null,
) {
    val isRemote: Boolean get() = !profile.isLocal && status == BackendStatus.CONNECTED
}

val LOCAL_NODE_PROFILE = ServerNodeProfile(id = LOCAL_NODE_ID, name = "本机", baseUrl = "")

class BackendRouter(
    private val localClientLazy: Lazy<MioClient>,
    val nodeStore: ServerNodeStore,
    private val cacheRoot: File,
    private val httpClientProvider: () -> OkHttpClient = { RemoteHttpClient.defaultClient() },
    private val onBackendSwitched: suspend (ActiveBackendState) -> Unit = {},
    private val loopbackServerProfileProvider: () -> ServerNodeProfile? = { null },
    private val nodeCacheRegistry: NodeCacheRegistry = NodeCacheRegistry(),
) {
    constructor(
        localClient: MioClient,
        nodeStore: ServerNodeStore,
        cacheRoot: File,
        httpClientProvider: () -> OkHttpClient = { RemoteHttpClient.defaultClient() },
        onBackendSwitched: suspend (ActiveBackendState) -> Unit = {},
    ) : this(lazyOf(localClient), nodeStore, cacheRoot, httpClientProvider, onBackendSwitched)

    val localClient: MioClient get() = localClientLazy.value

    private val switchMutex = Mutex()
    private val _activeRemote = MutableStateFlow<MioClient?>(null)
    val activeClient: Flow<MioClient> = _activeRemote.map { it ?: localClient }

    private val _state = MutableStateFlow(ActiveBackendState())
    val state: StateFlow<ActiveBackendState> = _state.asStateFlow()

    val current: MioClient get() = _activeRemote.value ?: localClient

    /**
     * 全平台唯一热切总插座：所有消费面（UI / Desktop / CLI / 测试）通过此单例自动随节点切换。
     */
    val socket: MioClient = SwitchableMioClient(this)

    /**
     * 在本机回环（独立 Server / 同进程 Rust）模式下同步预挂占位插销（零磁盘/网络阻塞、暂不连 SSE），
     * 确保 UI 首帧前绝不触碰 `localClientLazy`；待本机内核启动就绪后由 [connectLoopbackServer] 切入真实端口并开启 SSE。
     */
    fun primeLoopbackServer(profile: ServerNodeProfile) {
        val loopback = profile.copy(id = LOCAL_NODE_ID, name = profile.name.ifBlank { "本机 Server" })
        val previous = _activeRemote.value
        _activeRemote.value = RemoteMioClientFactory.build(
            profile = loopback,
            cacheRoot = cacheRoot,
            httpClient = httpClientProvider(),
            prewarmNow = false,
            autoStartStream = false,
        )
        _state.value = ActiveBackendState(profile = loopback, status = BackendStatus.CONNECTING)
        if (previous != null) runCatching { previous.close() }
    }

    suspend fun connectLoopbackServer(profile: ServerNodeProfile): Result<ActiveBackendState> = switchMutex.withLock {
        val loopback = profile.copy(id = LOCAL_NODE_ID, name = profile.name.ifBlank { "本机 Server" })
        val prevState = _state.value
        _state.value = prevState.copy(profile = loopback, status = BackendStatus.CONNECTING, errorMessage = null)
        val info = probe(loopback).getOrElse { err ->
            _state.value = prevState.copy(profile = loopback, status = BackendStatus.ERROR, errorMessage = err.message ?: "无法连接本机 Server")
            return@withLock Result.failure(err)
        }
        val enriched = loopback.copy(
            lastNodeId = info.nodeId,
            lastOsName = info.osName,
            lastCapabilities = info.capabilities,
        )
        val newRemote = RemoteMioClientFactory.createAndPrewarm(enriched, cacheRoot, httpClientProvider())
        val previous = _activeRemote.value
        _activeRemote.value = newRemote
        val next = ActiveBackendState(
            profile = enriched,
            status = BackendStatus.CONNECTED,
            remoteInfo = info,
            errorMessage = null,
        )
        _state.value = next
        nodeStore.setActiveNodeId(LOCAL_NODE_ID)
        if (previous != null) runCatching { previous.close() }
        nodeCacheRegistry.notifyNodeSwitched(prevState.profile.id, LOCAL_NODE_ID)
        runCatching { onBackendSwitched(next) }
        Result.success(next)
    }

    suspend fun probe(profile: ServerNodeProfile): Result<ServerInfoResponse> = runCatching {
        require(profile.normalizedBaseUrl().isNotBlank()) { "服务器地址不能为空" }
        RemoteHttpClient(profile, httpClientProvider()).probeInfo()
    }

    /**
     * 冷启动无缝恢复远端节点（零网络阻塞）：首帧前同步挂载从 L2 磁盘 SWR 注水的远端插销，
     * 立即呈现缓存会话与列表，随后由 [reconnectPrimedRemote] 在后台建连校对。
     */
    fun primeRemoteFromCache(profile: ServerNodeProfile) {
        if (profile.isLocal) return
        val prevId = _state.value.profile.id
        val previous = _activeRemote.value
        _activeRemote.value = RemoteMioClientFactory.build(
            profile = profile,
            cacheRoot = cacheRoot,
            httpClient = httpClientProvider(),
            prewarmNow = false,
        )
        _state.value = ActiveBackendState(profile = profile, status = BackendStatus.CONNECTING)
        if (previous != null) runCatching { previous.close() }
        nodeCacheRegistry.notifyNodeSwitched(prevId, profile.id)
    }

    /**
     * 后台完成 [primeRemoteFromCache] 的探活与 SWR 对齐；失败保留当前 SWR 视图并置 ERROR 供重试或切回本机。
     */
    suspend fun reconnectPrimedRemote(profile: ServerNodeProfile): Result<ActiveBackendState> = switchMutex.withLock {
        if (profile.isLocal) return@withLock Result.success(_state.value)
        if (_state.value.profile.id != profile.id) return@withLock Result.success(_state.value)
        val info = probe(profile).getOrElse { err ->
            if (_state.value.profile.id == profile.id) {
                _state.value = _state.value.copy(
                    status = BackendStatus.ERROR,
                    errorMessage = err.message ?: "无法连接远端服务器",
                )
            }
            return@withLock Result.failure(err)
        }
        val enrichedProfile = profile.copy(
            lastNodeId = info.nodeId,
            lastOsName = info.osName,
            lastCapabilities = info.capabilities,
        )
        val active = _activeRemote.value
        val client = if (active != null && active.nodeId == profile.id) {
            RemoteMioClientFactory.triggerBackgroundPrewarm(active)
            RemoteMioClientFactory.prewarmBlockingCore(active)
            active
        } else {
            RemoteMioClientFactory.createAndPrewarm(enrichedProfile, cacheRoot, httpClientProvider()).also {
                _activeRemote.value = it
                if (active != null) runCatching { active.close() }
            }
        }
        val next = ActiveBackendState(
            profile = enrichedProfile,
            status = BackendStatus.CONNECTED,
            remoteInfo = info,
            errorMessage = null,
        )
        _state.value = next
        nodeStore.upsert(enrichedProfile)
        nodeStore.setActiveNodeId(enrichedProfile.id)
        if (client.chat.selection.startupSnapshot().sessionId.isNotBlank()) {
            runCatching { onBackendSwitched(next) }
        }
        Result.success(next)
    }

    suspend fun switchToLocal(): Result<ActiveBackendState> {
        loopbackServerProfileProvider()?.let { loopback ->
            return connectLoopbackServer(loopback)
        }
        return switchMutex.withLock {
            val prevId = _state.value.profile.id
            val previous = _activeRemote.value
            _activeRemote.value = null
            val next = ActiveBackendState(profile = LOCAL_NODE_PROFILE, status = BackendStatus.LOCAL)
            _state.value = next
            nodeStore.setActiveNodeId(LOCAL_NODE_ID)
            if (previous != null) runCatching { previous.close() }
            nodeCacheRegistry.notifyNodeSwitched(prevId, LOCAL_NODE_ID)
            runCatching { onBackendSwitched(next) }
            Result.success(next)
        }
    }

    suspend fun switchToRemote(profile: ServerNodeProfile): Result<ActiveBackendState> {
        if (profile.isLocal) return switchToLocal()
        return switchMutex.withLock {
            val prevState = _state.value
            val prevId = prevState.profile.id
            _state.value = prevState.copy(status = BackendStatus.CONNECTING, errorMessage = null)
            val probeResult = probe(profile)
            val info = probeResult.getOrElse { err ->
                _state.value = prevState.copy(errorMessage = err.message ?: "无法连接远端服务器")
                return@withLock Result.failure(err)
            }
            val enrichedProfile = profile.copy(
                lastNodeId = info.nodeId,
                lastOsName = info.osName,
                lastCapabilities = info.capabilities,
            )
            val newRemote = RemoteMioClientFactory.createAndPrewarm(enrichedProfile, cacheRoot, httpClientProvider())
            val previous = _activeRemote.value
            _activeRemote.value = newRemote
            val next = ActiveBackendState(
                profile = enrichedProfile,
                status = BackendStatus.CONNECTED,
                remoteInfo = info,
                errorMessage = null,
            )
            _state.value = next
            nodeStore.upsert(enrichedProfile)
            nodeStore.setActiveNodeId(enrichedProfile.id)
            if (previous != null) runCatching { previous.close() }
            nodeCacheRegistry.notifyNodeSwitched(prevId, enrichedProfile.id)
            runCatching { onBackendSwitched(next) }
            Result.success(next)
        }
    }
}
