package com.mine.mio.core.server

import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.model.NodeRuntimeMode
import com.mine.mio.core.server.api.ServerCapabilities
import java.util.UUID

data class ServerConfig(
    val host: String = "127.0.0.1",
    val port: Int = 8765,
    val token: String = "",
    val nodeId: String = UUID.randomUUID().toString(),
    val nodeName: String = "Mio Server",
    val osName: String = System.getProperty("os.name").orEmpty(),
    val platform: HostPlatform = HostPlatform.detectJvm(),
    val runtimeMode: NodeRuntimeMode = NodeRuntimeMode.SERVER,
    val capabilities: Set<String> = setOf(ServerCapabilities.CORE_CHAT),
) {
    fun validate() {
        require(port in 0..65535) { "Port must be between 0 and 65535, got $port" }
        require(host.isNotBlank()) { "Host must not be blank" }
        if (!isLoopbackHost(host) && token.isBlank()) {
            throw IllegalArgumentException(
                "Refusing to bind non-loopback host '$host' without a non-empty Bearer token.",
            )
        }
    }

    companion object {
        fun isLoopbackHost(host: String): Boolean {
            val normalized = host.trim().lowercase()
            return normalized == "127.0.0.1" || normalized == "localhost" || normalized == "::1" || normalized == "[::1]"
        }
    }
}
