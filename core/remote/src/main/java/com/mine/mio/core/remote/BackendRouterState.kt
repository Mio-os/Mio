package com.mine.mio.core.remote

import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import com.mine.mio.core.server.api.ServerInfoResponse
import com.mine.mio.core.server.api.ServerNodeProfile
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

internal data class SwitchCommitOutcome(
    val superseded: Boolean,
    val previous: MioClient? = null,
    val next: ActiveBackendState? = null,
    val latch: CompletableDeferred<Result<ServerNodeProfile>>? = null,
)

internal data class LocalSwitchCommit(
    val generation: Long,
    val prevId: String,
    val previous: MioClient?,
    val next: ActiveBackendState,
    val latch: CompletableDeferred<Result<ServerNodeProfile>>?,
)

internal fun ServerNodeProfile.enrichedWith(info: ServerInfoResponse): ServerNodeProfile = copy(
    lastNodeId = info.nodeId,
    lastOsName = info.osName,
    lastCapabilities = info.capabilities,
)

internal fun closeClientQuietly(client: MioClient?, tag: String, context: String) {
    if (client == null) return
    try {
        client.close()
    } catch (c: CancellationException) {
        throw c
    } catch (err: Throwable) {
        MineLog.w(tag, "关闭旧节点客户端失败 ($context, nodeId=${client.nodeId})", err)
    }
}

internal fun buildPrimedLoopbackClient(
    loopback: ServerNodeProfile,
    cacheRoot: File,
    httpClient: OkHttpClient,
    latch: CompletableDeferred<Result<ServerNodeProfile>>,
    bootTimeoutMs: Long,
): MioClient = RemoteMioClientFactory.build(
    profile = loopback,
    cacheRoot = cacheRoot,
    httpClient = httpClient,
    prewarmNow = false,
    autoStartStream = false,
    awaitReadyProfile = {
        val outcome = withTimeoutOrNull(bootTimeoutMs) { latch.await() }
            ?: throw IOException("等待本机内核启动超时")
        outcome.getOrThrow()
    },
)

internal suspend fun probeRemoteNode(
    profile: ServerNodeProfile,
    httpClient: OkHttpClient,
    tag: String,
): Result<ServerInfoResponse> = try {
    require(profile.normalizedBaseUrl().isNotBlank()) { "服务器地址不能为空" }
    Result.success(RemoteHttpClient(profile, httpClient).probeInfo())
} catch (c: CancellationException) {
    throw c
} catch (err: Throwable) {
    MineLog.w(tag, "节点探活失败 (nodeId=${profile.id}, url=${profile.normalizedBaseUrl()}): ${err.message}")
    Result.failure(err)
}

internal suspend fun invokeBackendSwitchedSafely(
    tag: String,
    next: ActiveBackendState,
    callback: suspend (ActiveBackendState) -> Unit,
) {
    try {
        callback(next)
    } catch (c: CancellationException) {
        throw c
    } catch (err: Throwable) {
        MineLog.w(tag, "节点切换后回调 onBackendSwitched 失败 (nodeId=${next.profile.id})", err)
    }
}

// 恢复 lastStableState 时校验 `_activeRemote` 与 `_state` 是否一致：
// 若目标稳态为 LOCAL 或与当前 activeRemote 的 nodeId 不匹配，返回需摘除并关闭的过期客户端。
internal fun detachMismatchedActiveRemote(
    activeRemote: MutableStateFlow<MioClient?>,
    restored: ActiveBackendState,
): MioClient? {
    val active = activeRemote.value ?: return null
    val matches = when (restored.status) {
        BackendStatus.LOCAL -> false
        BackendStatus.CONNECTED, BackendStatus.ERROR -> active.nodeId == restored.profile.id
        BackendStatus.CONNECTING -> true
    }
    if (matches) return null
    activeRemote.value = null
    return active
}
