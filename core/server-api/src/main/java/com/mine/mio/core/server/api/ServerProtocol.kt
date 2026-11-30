package com.mine.mio.core.server.api

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

object ServerProtocol {
    const val VERSION = 1
    const val HEADER_PROTOCOL = "X-Mio-Protocol"
    const val API_PREFIX = "/api/v1"

    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        classDiscriminator = "type"
    }
}

object ServerCapabilities {
    const val CORE_CHAT = "core.chat"
    const val WORKENV = "workenv"
    const val KNOWLEDGE = "knowledge"
    const val MEMORY = "memory"
    const val SKILLS = "skills"
    const val PLUGINS = "plugins"
    const val AUTOMATION = "automation"
    const val FLOWS = "flows"
    const val MEDIA = "media"
    const val STATS = "stats"
    const val MOBILE = "mobile"
    const val DEVICE = "device"
    const val BROWSER = "browser"
    const val LOCAL_AUDIO = "local_audio"
    const val LIVE2D = "live2d"
}

object ApiErrorCodes {
    const val UNAUTHORIZED = "UNAUTHORIZED"
    const val NOT_FOUND = "NOT_FOUND"
    const val BAD_REQUEST = "BAD_REQUEST"
    const val CONFLICT = "CONFLICT"
    const val NOT_IMPLEMENTED = "NOT_IMPLEMENTED"
    const val INTERNAL_ERROR = "INTERNAL_ERROR"
}

@Serializable
data class ApiError(
    val code: String,
    val message: String,
    val retryable: Boolean = false,
)

@Serializable
data class HealthResponse(
    val ok: Boolean = true,
    val protocolVersion: Int = ServerProtocol.VERSION,
)

@Serializable
data class ServerInfoResponse(
    val nodeId: String,
    val name: String,
    val osName: String,
    val arch: String,
    val protocolVersion: Int = ServerProtocol.VERSION,
    val capabilities: Set<String> = emptySet(),
    val platform: String = "",
    val runtimeMode: String = "server",
)
