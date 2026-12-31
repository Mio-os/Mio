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

    // 与 docs/specs/contracts.json `nodeCapabilities.platform` 保持同步：未拿到节点能力集且非本机兜底时一律 Fail-Closed。
    companion object {
        private val PLATFORM_ONLY_CAPABILITIES: Set<String> = setOf(
            "browser",
            "mobile",
            "device",
            "linux_container",
            "linux_container.proot",
            "local_audio",
            "sandbox",
        )
    }

    // 只要节点宣告了能力集合（含本机直嵌 Rust / 远端节点）就严格按能力表判定；
    // 纯本机兜底（status == LOCAL 且 capabilities 为空）显式不支持 OS 沙箱；
    // 远端建连/错误等无能力集过渡态对平台专属能力一律 Fail-Closed 返回 false，与 Desktop 对齐。
    fun hasCapability(capability: String): Boolean = when {
        capabilities.isNotEmpty() -> capability in capabilities
        status == ActiveServerStatus.LOCAL -> capability != "sandbox"
        else -> capability !in PLATFORM_ONLY_CAPABILITIES
    }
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
