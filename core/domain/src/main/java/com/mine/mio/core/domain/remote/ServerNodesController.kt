package com.mine.mio.core.domain.remote

import kotlinx.coroutines.flow.StateFlow

const val LOCAL_SERVER_NODE_ID = "local"

data class RemoteServerNode(
    val id: String,
    val name: String,
    val baseUrl: String,
    val hasToken: Boolean = false,
    val lastOsName: String = "",
    val lastCapabilities: Set<String> = emptySet(),
)

data class RemoteServerNodeDraft(
    val id: String? = null,
    val name: String,
    val baseUrl: String,
    val token: String = "",
    val keepExistingToken: Boolean = false,
)

enum class ActiveServerStatus { LOCAL, CONNECTING, CONNECTED, ERROR }

data class ActiveServerState(
    val activeNodeId: String = LOCAL_SERVER_NODE_ID,
    val activeNodeName: String = "本机",
    val activeBaseUrl: String = "",
    val status: ActiveServerStatus = ActiveServerStatus.LOCAL,
    val remoteOsName: String = "",
    val capabilities: Set<String> = emptySet(),
    val sandboxBackend: String? = null,
    val sandboxReady: Boolean = false,
    val errorMessage: String? = null,
) {
    val isRemote: Boolean get() = activeNodeId != LOCAL_SERVER_NODE_ID && status == ActiveServerStatus.CONNECTED

    // 本机模式全开；远端按服务端宣告能力判定（兼容老服务端未填 capabilities 时放行）。
    fun hasCapability(capability: String): Boolean =
        !isRemote || capabilities.isEmpty() || capability in capabilities
}

data class RemoteProbeSummary(
    val nodeId: String,
    val name: String,
    val osName: String,
    val arch: String,
    val capabilities: Set<String>,
)

interface ServerNodesController {
    val nodes: StateFlow<List<RemoteServerNode>>
    val activeState: StateFlow<ActiveServerState>

    suspend fun probe(draft: RemoteServerNodeDraft): Result<RemoteProbeSummary>
    suspend fun saveNode(draft: RemoteServerNodeDraft): Result<RemoteServerNode>
    suspend fun deleteNode(id: String): Result<Unit>
    suspend fun switchToLocal(): Result<ActiveServerState>
    suspend fun switchToNode(id: String): Result<ActiveServerState>
}
