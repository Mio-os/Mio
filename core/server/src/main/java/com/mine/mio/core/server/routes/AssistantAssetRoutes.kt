package com.mine.mio.core.server.routes

import com.mine.mio.core.server.MioServerServices
import com.mine.mio.core.server.api.ApiErrorCodes
import com.mine.mio.core.server.api.NameDto
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.utils.io.toByteArray
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// 助手头像/聊天背景二进制资产路由（与 /user-profile/avatar 对称，独立于聊天图库，防止清未引用图片误删）：
// - POST /assistants/{id}/asset/{kind}?ext=jpg → 落服务端 assistant_assets/，返回服务端绝对路径 NameDto；
// - GET  /assistants/{id}/asset/{kind}         → 读取助手当前绑定资产字节供跨端缓存展示。
internal fun Route.installAssistantAssetRoutes(services: MioServerServices) {
    route("/assistants/{id}/asset/{kind}") {
        post {
            val id = call.requirePathParam("id") ?: return@post
            val kind = call.requirePathParam("kind") ?: return@post
            if (kind != "avatar") {
                return@post call.respondError(HttpStatusCode.BadRequest, ApiErrorCodes.BAD_REQUEST, "Unsupported asset kind: $kind")
            }
            val bytes = call.receiveChannel().toByteArray()
            if (bytes.isEmpty()) {
                return@post call.respondError(HttpStatusCode.BadRequest, ApiErrorCodes.BAD_REQUEST, "Empty asset bytes")
            }
            val ext = call.request.queryParameters["ext"]
                ?.lowercase()
                ?.takeIf { it in AllowedAssetExtensions }
                ?: "jpg"
            val baseDir = services.userProfileAvatarDir?.parentFile?.resolve("assistant_assets")
                ?: File(System.getProperty("java.io.tmpdir"), "mio-assistant-assets")
            val safeId = id.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "assistant" }
            val saved = withContext(Dispatchers.IO) {
                baseDir.mkdirs()
                val out = File(baseDir, "${safeId}_${kind}_${System.currentTimeMillis()}.$ext")
                out.writeBytes(bytes)
                out
            }
            call.respond(NameDto(saved.absolutePath))
        }
        get {
            val id = call.requirePathParam("id") ?: return@get
            val kind = call.requirePathParam("kind") ?: return@get
            if (kind != "avatar") {
                return@get call.respondError(HttpStatusCode.BadRequest, ApiErrorCodes.BAD_REQUEST, "Unsupported asset kind: $kind")
            }
            val assistant = services.assistants.getById(id)
                ?: return@get call.respondNotFound("Assistant '$id' not found")
            val path = assistant.avatar
            if (path.isBlank()) return@get call.respondNotFound("Assistant $kind not set")
            val file = File(path)
            if (!file.isFile) return@get call.respondNotFound("Assistant $kind file missing")
            val bytes = withContext(Dispatchers.IO) { file.readBytes() }
            val safe = resolveSafeRawFileHeaders(rawMimeForExt(file.extension), file.name)
            call.applyRawFileSecurityHeaders(safe.forceAttachment)
            call.respondBytes(bytes, safe.contentType)
        }
    }
}

private val AllowedAssetExtensions = setOf("jpg", "jpeg", "png", "webp", "gif")

private fun rawMimeForExt(ext: String): String = when (ext.lowercase()) {
    "png" -> "image/png"
    "gif" -> "image/gif"
    "webp" -> "image/webp"
    "jpg", "jpeg" -> "image/jpeg"
    "avif" -> "image/avif"
    "bmp" -> "image/bmp"
    "svg" -> "image/svg+xml"
    "html", "htm" -> "text/html"
    "xml" -> "application/xml"
    "pdf" -> "application/pdf"
    else -> "application/octet-stream"
}
