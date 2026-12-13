package com.mine.mio.core.domain.remote

import com.mine.mio.core.model.NodeRuntimeMode
import kotlinx.coroutines.flow.StateFlow

data class LocalNodeServerState(
    val mode: NodeRuntimeMode = NodeRuntimeMode.EMBEDDED,
    val useRustEngine: Boolean = false,
    val rustEngineAvailable: Boolean = false,
    val running: Boolean = false,
    val starting: Boolean = false,
    val port: Int = DEFAULT_LOCAL_SERVER_PORT,
    val exposeLan: Boolean = false,
    val nodeId: String = "",
    val nodeName: String = "",
    val token: String = "",
    val loopbackUrl: String = "",
    val lanUrls: List<String> = emptyList(),
    val processPid: Int? = null,
    val lastError: String? = null,
) {
    val isServerMode: Boolean get() = mode.isServer
    val bindHost: String get() = if (exposeLan) "0.0.0.0" else "127.0.0.1"

    companion object {
        const val DEFAULT_LOCAL_SERVER_PORT: Int = 8765
    }
}

interface LocalNodeServerController {
    val state: StateFlow<LocalNodeServerState>

    suspend fun setServerModeEnabled(enabled: Boolean): Result<LocalNodeServerState>
    suspend fun setRustEngineEnabled(enabled: Boolean): Result<LocalNodeServerState>
    suspend fun updateConfig(port: Int, exposeLan: Boolean): Result<LocalNodeServerState>
    suspend fun rotateToken(): Result<LocalNodeServerState>
    suspend fun refreshStatus()
}
