package com.mine.mio.core.remote

import com.mine.mio.core.domain.remote.NodeCacheRegistry
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import com.mine.mio.core.server.api.ServerInfoResponse
import com.mine.mio.core.server.api.ServerNodeProfile
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import okhttp3.OkHttpClient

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
        context: String = "abort",
    ) {
        var latch: CompletableDeferred<Result<ServerNodeProfile>>? = null
        var staleRemote: MioClient? = null
        var restoredId = LOCAL_NODE_ID
        synchronized(stateLock) {
            if (switchGeneration.get() == gen) {
                val restored = lastStableState
                _state.value = restored
                restoredId = restored.profile.id
                staleRemote = detachMismatchedActiveRemote(_activeRemote, restored)
                if (failLoopbackLatch) {
                    latch = swapLoopbackLatchLocked(null)
                }
            }
        }
        closeClientQuietly(staleRemote, TAG, "$context.restore")
        staleRemote?.let { nodeCacheRegistry.notifyNodeSwitched(it.nodeId, restoredId) }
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
        closeClientQuietly(newRemote, TAG, "$context.abort")
        throw t
    }

    private fun swapLoopbackLatchLocked(
        next: CompletableDeferred<Result<ServerNodeProfile>>?,
    ): CompletableDeferred<Result<ServerNodeProfile>>? {
        val prev = loopbackBootLatch
        loopbackBootLatch = next
        return prev
    }

    private suspend fun finishCommittedSwitch(
        gen: Long,
        next: ActiveBackendState,
        enrichedProfile: ServerNodeProfile?,
        activeNodeId: String,
        prevIdForCache: String?,
    ) {
        if (enrichedProfile != null && switchGeneration.get() == gen) {
            nodeStore.upsert(enrichedProfile)
        }
        if (switchGeneration.get() == gen) {
            nodeStore.setActiveNodeId(activeNodeId)
        }
        if (switchGeneration.get() == gen) {
            if (prevIdForCache != null) {
                nodeCacheRegistry.notifyNodeSwitched(prevIdForCache, activeNodeId)
            }
            invokeBackendSwitchedSafely(TAG, next, onBackendSwitched)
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
        val built = buildPrimedLoopbackClient(loopback, cacheRoot, httpClientProvider(), latch, bootTimeoutMs)
        var previous: MioClient? = null
        var obsoleteLatch: CompletableDeferred<Result<ServerNodeProfile>>? = null
        synchronized(stateLock) {
            switchGeneration.incrementAndGet()
            obsoleteLatch = swapLoopbackLatchLocked(latch)
            previous = _activeRemote.value
            _activeRemote.value = built
            if (previous != null) {
                lastStableState = ActiveBackendState()
            }
            setStateLocked(ActiveBackendState(profile = loopback, status = BackendStatus.CONNECTING))
        }
        obsoleteLatch?.complete(Result.failure(CancellationException("本机回环启动已重置")))
        closeClientQuietly(previous, TAG, "primeLoopbackServer")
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
            restoreStableOnAbort(gen, failLoopbackLatch = true, error = err, context = "connectLoopbackServer")
            throw err
        }
        if (switchGeneration.get() != gen) {
            return Result.failure(IllegalStateException("本机回环连接已被更新的节点切换取代"))
        }
        val enriched = loopback.enrichedWith(info)
        val newRemote = try {
            RemoteMioClientFactory.createAndPrewarm(
                profile = enriched,
                cacheRoot = cacheRoot,
                httpClient = httpClientProvider(),
                onCapabilitiesChanged = { refreshActiveCapabilities(LOCAL_NODE_ID) },
            )
        } catch (err: Throwable) {
            restoreStableOnAbort(gen, failLoopbackLatch = true, error = err, context = "connectLoopbackServer")
            throw err
        }
        val commit = commitConnectedClient(gen, newRemote, enriched, info, clearLoopbackLatch = true, context = "connectLoopbackServer")
        if (commit.superseded) {
            closeClientQuietly(newRemote, TAG, "connectLoopbackServer.superseded")
            return Result.failure(IllegalStateException("本机回环连接已被更新的节点切换取代"))
        }
        val next = requireNotNull(commit.next)
        // 先关闭旧占位客户端取消其内部失效流，再放行外部在途请求直达实端口，避免冗余重复请求
        closeClientQuietly(commit.previous, TAG, "connectLoopbackServer")
        commit.latch?.complete(Result.success(enriched))
        finishCommittedSwitch(gen, next, enrichedProfile = null, activeNodeId = LOCAL_NODE_ID, prevIdForCache = prevId)
        return Result.success(next)
    }

    suspend fun probe(profile: ServerNodeProfile): Result<ServerInfoResponse> =
        probeRemoteNode(profile, httpClientProvider(), TAG)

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
            val updated = latest.profile.enrichedWith(info)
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
            if (previous != null) {
                lastStableState = ActiveBackendState()
            }
            setStateLocked(ActiveBackendState(profile = profile, status = BackendStatus.CONNECTING))
            obsoleteLatch = swapLoopbackLatchLocked(null)
        }
        closeClientQuietly(previous, TAG, "primeRemoteFromCache")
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
            restoreStableOnAbort(gen, context = "reconnectPrimedRemote")
            throw err
        }
        if (switchGeneration.get() != gen) {
            return Result.failure(IllegalStateException("远端重连已被更新的节点切换取代"))
        }
        val enrichedProfile = profile.enrichedWith(info)
        val createdClient = try {
            if (primedClient != null && primedClient.nodeId == profile.id) {
                RemoteMioClientFactory.triggerBackgroundPrewarm(
                    primedClient,
                    enrichedProfile.lastCapabilities.takeIf { it.isNotEmpty() },
                )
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
            restoreStableOnAbort(gen, context = "reconnectPrimedRemote")
            throw err
        }
        val commit = commitConnectedClient(gen, createdClient, enrichedProfile, info, clearLoopbackLatch = false, context = "reconnectPrimedRemote")
        if (commit.superseded) {
            closeClientQuietly(createdClient, TAG, "reconnectPrimedRemote.superseded")
            return Result.failure(IllegalStateException("远端重连已被更新的节点切换取代"))
        }
        val next = requireNotNull(commit.next)
        closeClientQuietly(commit.previous, TAG, "reconnectPrimedRemote")
        finishCommittedSwitch(gen, next, enrichedProfile, activeNodeId = enrichedProfile.id, prevIdForCache = null)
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
            LocalSwitchCommit(nextGen, prevId, previous, next, swapLoopbackLatchLocked(null))
        }
        closeClientQuietly(commit.previous, TAG, "switchToLocal")
        commit.latch?.complete(Result.failure(CancellationException("已切换至本机模式")))
        finishCommittedSwitch(commit.generation, commit.next, enrichedProfile = null, activeNodeId = LOCAL_NODE_ID, prevIdForCache = commit.prevId)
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
                var staleRemote: MioClient? = null
                var restoredId = LOCAL_NODE_ID
                synchronized(stateLock) {
                    if (switchGeneration.get() == gen) {
                        val restored = lastStableState.copy(errorMessage = err.message ?: "无法连接远端服务器")
                        setStateLocked(restored)
                        restoredId = restored.profile.id
                        staleRemote = detachMismatchedActiveRemote(_activeRemote, restored)
                    }
                }
                closeClientQuietly(staleRemote, TAG, "switchToRemote.failed")
                staleRemote?.let { nodeCacheRegistry.notifyNodeSwitched(it.nodeId, restoredId) }
                return Result.failure(err)
            }
        } catch (err: Throwable) {
            restoreStableOnAbort(gen, context = "switchToRemote")
            throw err
        }
        if (switchGeneration.get() != gen) {
            return Result.failure(IllegalStateException("远端节点切换已被更新的切换请求取代"))
        }
        val enrichedProfile = profile.enrichedWith(info)
        val newRemote = try {
            RemoteMioClientFactory.createAndPrewarm(
                profile = enrichedProfile,
                cacheRoot = cacheRoot,
                httpClient = httpClientProvider(),
                onCapabilitiesChanged = { refreshActiveCapabilities(enrichedProfile.id) },
            )
        } catch (err: Throwable) {
            restoreStableOnAbort(gen, context = "switchToRemote")
            throw err
        }
        val commit = commitConnectedClient(gen, newRemote, enrichedProfile, info, clearLoopbackLatch = true, context = "switchToRemote")
        if (commit.superseded) {
            closeClientQuietly(newRemote, TAG, "switchToRemote.superseded")
            return Result.failure(IllegalStateException("远端节点切换已被更新的切换请求取代"))
        }
        val next = requireNotNull(commit.next)
        closeClientQuietly(commit.previous, TAG, "switchToRemote")
        commit.latch?.complete(Result.failure(CancellationException("已切换至远端节点")))
        finishCommittedSwitch(gen, next, enrichedProfile, activeNodeId = enrichedProfile.id, prevIdForCache = prevId)
        return Result.success(next)
    }

    companion object {
        private const val TAG = "BackendRouter"
        private const val DEFAULT_LOOPBACK_BOOT_TIMEOUT_MS = 25_000L
    }
}
