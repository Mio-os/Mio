package com.mine.mio.core.remote

import com.mine.mio.core.domain.remote.NodeCacheRegistry
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import com.mine.mio.core.server.api.ServerInfoResponse
import com.mine.mio.core.server.api.ServerNodeProfile
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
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

    private val stateLock = Any()
    private val switchGeneration = AtomicLong(0L)
    private var loopbackBootLatch: CompletableDeferred<Result<ServerNodeProfile>>? = null
    private var lastStableState: ActiveBackendState = ActiveBackendState()
    private val _activeRemote = MutableStateFlow<MioClient?>(null)
    val activeClient: Flow<MioClient> = _activeRemote.map { it ?: localClient }

    private val _state = MutableStateFlow(lastStableState)
    val state: StateFlow<ActiveBackendState> = _state.asStateFlow()

    val current: MioClient get() = _activeRemote.value ?: localClient

    /**
     * 全平台唯一热切总插座：所有消费面（UI / Desktop / CLI / 测试）通过此单例自动随节点切换。
     */
    val socket: MioClient = SwitchableMioClient(this)

    internal fun currentGeneration(): Long = switchGeneration.get()

    private data class SwitchCommitOutcome(
        val superseded: Boolean,
        val previous: MioClient? = null,
        val next: ActiveBackendState? = null,
        val latch: CompletableDeferred<Result<ServerNodeProfile>>? = null,
    )

    private data class LocalSwitchCommit(
        val generation: Long,
        val prevId: String,
        val previous: MioClient?,
        val next: ActiveBackendState,
        val latch: CompletableDeferred<Result<ServerNodeProfile>>?,
    )

    private fun setStateLocked(next: ActiveBackendState) {
        _state.value = next
        if (next.status != BackendStatus.CONNECTING) {
            lastStableState = next
        }
    }

    private fun restoreStableOnAbort(
        gen: Long,
        failLoopbackLatch: Boolean = false,
        error: Throwable? = null,
    ) {
        var latch: CompletableDeferred<Result<ServerNodeProfile>>? = null
        synchronized(stateLock) {
            if (switchGeneration.get() == gen) {
                _state.value = lastStableState
                if (failLoopbackLatch) {
                    latch = swapLoopbackLatchLocked(null)
                }
            }
        }
        if (error != null) {
            latch?.complete(Result.failure(error))
        }
    }

    private fun commitConnectedClient(
        gen: Long,
        newRemote: MioClient?,
        enrichedProfile: ServerNodeProfile,
        info: ServerInfoResponse,
        clearLoopbackLatch: Boolean,
        context: String,
    ): SwitchCommitOutcome = try {
        synchronized(stateLock) {
            if (switchGeneration.get() != gen) {
                SwitchCommitOutcome(superseded = true)
            } else {
                val previous = if (newRemote != null) {
                    _activeRemote.value.also { _activeRemote.value = newRemote }
                } else {
                    null
                }
                val next = ActiveBackendState(
                    profile = enrichedProfile,
                    status = BackendStatus.CONNECTED,
                    remoteInfo = info,
                    errorMessage = null,
                )
                setStateLocked(next)
                SwitchCommitOutcome(
                    superseded = false,
                    previous = previous,
                    next = next,
                    latch = if (clearLoopbackLatch) swapLoopbackLatchLocked(null) else null,
                )
            }
        }
    } catch (t: Throwable) {
        closeQuietly(newRemote, "$context.abort")
        throw t
    }

    private fun swapLoopbackLatchLocked(
        next: CompletableDeferred<Result<ServerNodeProfile>>?,
    ): CompletableDeferred<Result<ServerNodeProfile>>? {
        val prev = loopbackBootLatch
        loopbackBootLatch = next
        return prev
    }

    private fun closeQuietly(client: MioClient?, context: String) {
        if (client == null) return
        try {
            client.close()
        } catch (c: CancellationException) {
            throw c
        } catch (err: Throwable) {
            MineLog.w(TAG, "关闭旧节点客户端失败 ($context, nodeId=${client.nodeId})", err)
        }
    }

    private suspend fun invokeOnBackendSwitched(next: ActiveBackendState) {
        try {
            onBackendSwitched(next)
        } catch (c: CancellationException) {
            throw c
        } catch (err: Throwable) {
            MineLog.w(TAG, "节点切换后回调 onBackendSwitched 失败 (nodeId=${next.profile.id})", err)
        }
    }

    /**
     * 在本机回环（独立 Server / 同进程 Rust）模式下同步预挂占位插销（零磁盘/网络阻塞、暂不连 SSE），
     * 确保 UI 首帧前绝不触碰 `localClientLazy`；启动窗口内的挂起请求会在此门闸静默等待真实端口就绪后
     * 透明转发至实端口，绝不向死占位端口（如 8765）发出注定失败的连接。
     */
    fun primeLoopbackServer(
        profile: ServerNodeProfile,
        bootTimeoutMs: Long = DEFAULT_LOOPBACK_BOOT_TIMEOUT_MS,
    ) {
        val loopback = profile.copy(id = LOCAL_NODE_ID, name = profile.name.ifBlank { "本机 Server" })
        val latch = CompletableDeferred<Result<ServerNodeProfile>>()
        val built = RemoteMioClientFactory.build(
            profile = loopback,
            cacheRoot = cacheRoot,
            httpClient = httpClientProvider(),
            prewarmNow = false,
            autoStartStream = false,
            awaitReadyProfile = {
                val outcome = withTimeoutOrNull(bootTimeoutMs) { latch.await() }
                    ?: throw IOException("等待本机内核启动超时")
                outcome.getOrThrow()
            },
        )
        var previous: MioClient? = null
        var obsoleteLatch: CompletableDeferred<Result<ServerNodeProfile>>? = null
        synchronized(stateLock) {
            switchGeneration.incrementAndGet()
            obsoleteLatch = swapLoopbackLatchLocked(latch)
            previous = _activeRemote.value
            _activeRemote.value = built
            setStateLocked(ActiveBackendState(profile = loopback, status = BackendStatus.CONNECTING))
        }
        obsoleteLatch?.complete(Result.failure(CancellationException("本机回环启动已重置")))
        closeQuietly(previous, "primeLoopbackServer")
    }

    /**
     * 本机回环启动失败时解除占位门闸并上报真实原因（供 [LocalNodeServerControllerImpl] 调用）。
     */
    fun failLoopbackBootstrap(error: Throwable) {
        var latch: CompletableDeferred<Result<ServerNodeProfile>>? = null
        synchronized(stateLock) {
            val current = _state.value
            if (current.profile.isLocal && current.status != BackendStatus.CONNECTED) {
                setStateLocked(
                    current.copy(
                        status = BackendStatus.ERROR,
                        errorMessage = error.message ?: "本机内核启动失败",
                    ),
                )
            }
            latch = swapLoopbackLatchLocked(null)
        }
        latch?.complete(Result.failure(error))
    }

    suspend fun connectLoopbackServer(
        profile: ServerNodeProfile,
        prefetchedInfo: ServerInfoResponse? = null,
    ): Result<ActiveBackendState> {
        val loopback = profile.copy(id = LOCAL_NODE_ID, name = profile.name.ifBlank { "本机 Server" })
        val (gen, prevId) = synchronized(stateLock) {
            val nextGen = switchGeneration.incrementAndGet()
            val curId = _state.value.profile.id
            setStateLocked(lastStableState.copy(profile = loopback, status = BackendStatus.CONNECTING, errorMessage = null))
            nextGen to curId
        }
        val info = try {
            prefetchedInfo ?: probe(loopback).getOrElse { err ->
                var failedLatch: CompletableDeferred<Result<ServerNodeProfile>>? = null
                synchronized(stateLock) {
                    if (switchGeneration.get() == gen) {
                        setStateLocked(
                            lastStableState.copy(
                                profile = loopback,
                                status = BackendStatus.ERROR,
                                errorMessage = err.message ?: "无法连接本机 Server",
                            ),
                        )
                        failedLatch = swapLoopbackLatchLocked(null)
                    }
                }
                failedLatch?.complete(Result.failure(err))
                return Result.failure(err)
            }
        } catch (err: Throwable) {
            restoreStableOnAbort(gen, failLoopbackLatch = true, error = err)
            throw err
        }
        if (switchGeneration.get() != gen) {
            return Result.failure(IllegalStateException("本机回环连接已被更新的节点切换取代"))
        }
        val enriched = loopback.copy(
            lastNodeId = info.nodeId,
            lastOsName = info.osName,
            lastCapabilities = info.capabilities,
        )
        val newRemote = try {
            RemoteMioClientFactory.createAndPrewarm(
                profile = enriched,
                cacheRoot = cacheRoot,
                httpClient = httpClientProvider(),
                onCapabilitiesChanged = { refreshActiveCapabilities(LOCAL_NODE_ID) },
            )
        } catch (err: Throwable) {
            restoreStableOnAbort(gen, failLoopbackLatch = true, error = err)
            throw err
        }
        val commit = commitConnectedClient(
            gen = gen,
            newRemote = newRemote,
            enrichedProfile = enriched,
            info = info,
            clearLoopbackLatch = true,
            context = "connectLoopbackServer",
        )
        if (commit.superseded) {
            closeQuietly(newRemote, "connectLoopbackServer.superseded")
            return Result.failure(IllegalStateException("本机回环连接已被更新的节点切换取代"))
        }
        val next = requireNotNull(commit.next)
        // 先关闭旧占位客户端取消其内部失效流，再放行外部在途请求直达实端口，避免冗余重复请求
        closeQuietly(commit.previous, "connectLoopbackServer")
        commit.latch?.complete(Result.success(enriched))
        if (switchGeneration.get() == gen) {
            nodeStore.setActiveNodeId(LOCAL_NODE_ID)
        }
        if (switchGeneration.get() == gen) {
            nodeCacheRegistry.notifyNodeSwitched(prevId, LOCAL_NODE_ID)
            invokeOnBackendSwitched(next)
        }
        return Result.success(next)
    }

    suspend fun probe(profile: ServerNodeProfile): Result<ServerInfoResponse> = try {
        require(profile.normalizedBaseUrl().isNotBlank()) { "服务器地址不能为空" }
        Result.success(RemoteHttpClient(profile, httpClientProvider()).probeInfo())
    } catch (c: CancellationException) {
        throw c
    } catch (err: Throwable) {
        MineLog.w(TAG, "节点探活失败 (nodeId=${profile.id}, url=${profile.normalizedBaseUrl()}): ${err.message}")
        Result.failure(err)
    }

    private suspend fun refreshActiveCapabilities(expectedNodeId: String) {
        val (gen, snapshot) = synchronized(stateLock) {
            val cur = _state.value
            if (cur.profile.id != expectedNodeId || cur.status != BackendStatus.CONNECTED) return
            switchGeneration.get() to cur
        }
        val info = probe(snapshot.profile).getOrNull() ?: return
        val updatedProfile = synchronized(stateLock) {
            if (switchGeneration.get() != gen) return
            val latest = _state.value
            if (latest.profile.id != expectedNodeId || latest.status != BackendStatus.CONNECTED) return
            val updated = latest.profile.copy(
                lastNodeId = info.nodeId,
                lastOsName = info.osName,
                lastCapabilities = info.capabilities,
            )
            setStateLocked(latest.copy(profile = updated, remoteInfo = info))
            updated
        }
        if (!updatedProfile.isLocal && switchGeneration.get() == gen) {
            try {
                nodeStore.upsert(updatedProfile)
            } catch (c: CancellationException) {
                throw c
            } catch (err: Throwable) {
                MineLog.w(TAG, "刷新节点能力后写回配置失败 (nodeId=${updatedProfile.id})", err)
            }
        }
    }

    /**
     * 冷启动无缝恢复远端节点（零网络阻塞）：首帧前同步挂载从 L2 磁盘 SWR 注水的远端插销，
     * 立即呈现缓存会话与列表，随后由 [reconnectPrimedRemote] 在后台建连校对。
     */
    fun primeRemoteFromCache(profile: ServerNodeProfile) {
        if (profile.isLocal) return
        val built = RemoteMioClientFactory.build(
            profile = profile,
            cacheRoot = cacheRoot,
            httpClient = httpClientProvider(),
            prewarmNow = false,
            onCapabilitiesChanged = { refreshActiveCapabilities(profile.id) },
        )
        var prevId = LOCAL_NODE_ID
        var previous: MioClient? = null
        var obsoleteLatch: CompletableDeferred<Result<ServerNodeProfile>>? = null
        synchronized(stateLock) {
            switchGeneration.incrementAndGet()
            prevId = _state.value.profile.id
            previous = _activeRemote.value
            _activeRemote.value = built
            setStateLocked(ActiveBackendState(profile = profile, status = BackendStatus.CONNECTING))
            obsoleteLatch = swapLoopbackLatchLocked(null)
        }
        closeQuietly(previous, "primeRemoteFromCache")
        obsoleteLatch?.complete(Result.failure(CancellationException("已切换至远端节点")))
        nodeCacheRegistry.notifyNodeSwitched(prevId, profile.id)
    }

    /**
     * 后台完成 [primeRemoteFromCache] 的探活与 SWR 对齐；失败保留当前 SWR 视图并置 ERROR 供重试或切回本机。
     */
    suspend fun reconnectPrimedRemote(profile: ServerNodeProfile): Result<ActiveBackendState> {
        val (gen, primedClient) = synchronized(stateLock) {
            if (profile.isLocal) return Result.success(_state.value)
            if (_state.value.profile.id != profile.id) return Result.success(_state.value)
            val nextGen = switchGeneration.incrementAndGet()
            nextGen to _activeRemote.value
        }
        val info = try {
            probe(profile).getOrElse { err ->
                synchronized(stateLock) {
                    if (switchGeneration.get() == gen && _state.value.profile.id == profile.id) {
                        setStateLocked(
                            _state.value.copy(
                                status = BackendStatus.ERROR,
                                errorMessage = err.message ?: "无法连接远端服务器",
                            ),
                        )
                    }
                }
                return Result.failure(err)
            }
        } catch (err: Throwable) {
            restoreStableOnAbort(gen)
            throw err
        }
        if (switchGeneration.get() != gen) {
            return Result.failure(IllegalStateException("远端重连已被更新的节点切换取代"))
        }
        val enrichedProfile = profile.copy(
            lastNodeId = info.nodeId,
            lastOsName = info.osName,
            lastCapabilities = info.capabilities,
        )
        val createdClient = try {
            if (primedClient != null && primedClient.nodeId == profile.id) {
                RemoteMioClientFactory.triggerBackgroundPrewarm(primedClient)
                RemoteMioClientFactory.prewarmBlockingCore(primedClient)
                null
            } else {
                RemoteMioClientFactory.createAndPrewarm(
                    profile = enrichedProfile,
                    cacheRoot = cacheRoot,
                    httpClient = httpClientProvider(),
                    onCapabilitiesChanged = { refreshActiveCapabilities(enrichedProfile.id) },
                )
            }
        } catch (err: Throwable) {
            restoreStableOnAbort(gen)
            throw err
        }
        val commit = commitConnectedClient(
            gen = gen,
            newRemote = createdClient,
            enrichedProfile = enrichedProfile,
            info = info,
            clearLoopbackLatch = false,
            context = "reconnectPrimedRemote",
        )
        if (commit.superseded) {
            closeQuietly(createdClient, "reconnectPrimedRemote.superseded")
            return Result.failure(IllegalStateException("远端重连已被更新的节点切换取代"))
        }
        val next = requireNotNull(commit.next)
        closeQuietly(commit.previous, "reconnectPrimedRemote")
        if (switchGeneration.get() == gen) {
            nodeStore.upsert(enrichedProfile)
        }
        if (switchGeneration.get() == gen) {
            nodeStore.setActiveNodeId(enrichedProfile.id)
        }
        if (switchGeneration.get() == gen) {
            invokeOnBackendSwitched(next)
        }
        return Result.success(next)
    }

    suspend fun switchToLocal(): Result<ActiveBackendState> {
        loopbackServerProfileProvider()?.let { loopback ->
            return connectLoopbackServer(loopback)
        }
        val commit = synchronized(stateLock) {
            val nextGen = switchGeneration.incrementAndGet()
            val prevId = _state.value.profile.id
            val previous = _activeRemote.value
            _activeRemote.value = null
            val next = ActiveBackendState(profile = LOCAL_NODE_PROFILE, status = BackendStatus.LOCAL)
            setStateLocked(next)
            LocalSwitchCommit(
                generation = nextGen,
                prevId = prevId,
                previous = previous,
                next = next,
                latch = swapLoopbackLatchLocked(null),
            )
        }
        closeQuietly(commit.previous, "switchToLocal")
        commit.latch?.complete(Result.failure(CancellationException("已切换至本机模式")))
        if (switchGeneration.get() == commit.generation) {
            nodeStore.setActiveNodeId(LOCAL_NODE_ID)
        }
        if (switchGeneration.get() == commit.generation) {
            nodeCacheRegistry.notifyNodeSwitched(commit.prevId, LOCAL_NODE_ID)
            invokeOnBackendSwitched(commit.next)
        }
        return Result.success(commit.next)
    }

    suspend fun switchToRemote(profile: ServerNodeProfile): Result<ActiveBackendState> {
        if (profile.isLocal) return switchToLocal()
        val (gen, prevId) = synchronized(stateLock) {
            val nextGen = switchGeneration.incrementAndGet()
            val curId = _state.value.profile.id
            setStateLocked(lastStableState.copy(status = BackendStatus.CONNECTING, errorMessage = null))
            nextGen to curId
        }
        val info = try {
            probe(profile).getOrElse { err ->
                synchronized(stateLock) {
                    if (switchGeneration.get() == gen) {
                        setStateLocked(lastStableState.copy(errorMessage = err.message ?: "无法连接远端服务器"))
                    }
                }
                return Result.failure(err)
            }
        } catch (err: Throwable) {
            restoreStableOnAbort(gen)
            throw err
        }
        if (switchGeneration.get() != gen) {
            return Result.failure(IllegalStateException("远端节点切换已被更新的切换请求取代"))
        }
        val enrichedProfile = profile.copy(
            lastNodeId = info.nodeId,
            lastOsName = info.osName,
            lastCapabilities = info.capabilities,
        )
        val newRemote = try {
            RemoteMioClientFactory.createAndPrewarm(
                profile = enrichedProfile,
                cacheRoot = cacheRoot,
                httpClient = httpClientProvider(),
                onCapabilitiesChanged = { refreshActiveCapabilities(enrichedProfile.id) },
            )
        } catch (err: Throwable) {
            restoreStableOnAbort(gen)
            throw err
        }
        val commit = commitConnectedClient(
            gen = gen,
            newRemote = newRemote,
            enrichedProfile = enrichedProfile,
            info = info,
            clearLoopbackLatch = true,
            context = "switchToRemote",
        )
        if (commit.superseded) {
            closeQuietly(newRemote, "switchToRemote.superseded")
            return Result.failure(IllegalStateException("远端节点切换已被更新的切换请求取代"))
        }
        val next = requireNotNull(commit.next)
        closeQuietly(commit.previous, "switchToRemote")
        commit.latch?.complete(Result.failure(CancellationException("已切换至远端节点")))
        if (switchGeneration.get() == gen) {
            nodeStore.upsert(enrichedProfile)
        }
        if (switchGeneration.get() == gen) {
            nodeStore.setActiveNodeId(enrichedProfile.id)
        }
        if (switchGeneration.get() == gen) {
            nodeCacheRegistry.notifyNodeSwitched(prevId, enrichedProfile.id)
            invokeOnBackendSwitched(next)
        }
        return Result.success(next)
    }

    companion object {
        private const val TAG = "BackendRouter"
        private const val DEFAULT_LOOPBACK_BOOT_TIMEOUT_MS = 25_000L
    }
}
