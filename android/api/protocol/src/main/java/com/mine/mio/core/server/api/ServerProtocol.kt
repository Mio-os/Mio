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
        coerceInputValues = true
        classDiscriminator = "type"
    }
}

/**
 * `/api/v1/info` 下发的标准节点能力词典（与 Rust `mio_model::capabilities` 100% 对齐）。
 * 仅描述「当前所连节点」的后端业务与宿主机工具能力；UI 壳自身能力（托盘/桌宠/流体云等）由各端客户端本地维护。
 */
object ServerCapabilities {
    // ── 通用核心能力（JVM 与 Rust 双核常态宣告）──
    const val CORE_CHAT = "core.chat"
    const val WORKSPACE = "workspace"
    const val KNOWLEDGE = "knowledge"
    const val MEMORY = "memory"
    const val SKILLS = "skills"
    const val PLUGINS = "plugins"
    const val AUTOMATION = "automation"
    const val MEDIA = "media"
    const val STATS = "stats"
    const val WEB_SEARCH = "web_search"
    const val VOICE = "voice"
    const val CREATION = "creation"
    const val OBSERVABILITY_FLOW = "observability.flow"

    // ── 平台插头专属能力（按注入插头与宿主机探测动态宣告）──
    const val BROWSER = "browser"
    const val MOBILE = "mobile"
    const val DEVICE = "device"
    const val LINUX_CONTAINER = "linux_container"
    const val LINUX_CONTAINER_PROOT = "linux_container.proot"
    const val LOCAL_AUDIO = "local_audio"
    const val SANDBOX = "sandbox"
}

object ApiErrorCodes {
    const val UNAUTHORIZED = "UNAUTHORIZED"
    const val FORBIDDEN = "FORBIDDEN"
    const val NOT_FOUND = "NOT_FOUND"
    const val BAD_REQUEST = "BAD_REQUEST"
    const val CONFLICT = "CONFLICT"
    const val TOO_MANY_REQUESTS = "TOO_MANY_REQUESTS"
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
data class ApiErrorEnvelope(
    val error: ApiError,
    val retryAfterSeconds: Long? = null,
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
    val sandboxBackend: String? = null,
    val sandboxReady: Boolean = false,
)
