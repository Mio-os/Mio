package com.mine.mio.core.server.routes

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.withCharset
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.header

internal const val FILE_RAW_CSP_HEADER = "default-src 'none'; sandbox"
internal const val PLUGIN_UI_ASSET_CSP_HEADER = "sandbox allow-scripts allow-forms"

// 即使经扩展名表归一化为 text/plain（如 FileClassifier 对 html/svg/xml/js 的处理），
// 原始字节路由也一律强制按附件下载，杜绝同源 Web Cookie 下存储型 XSS。
private val FORCED_DOWNLOAD_EXTENSIONS = setOf(
    "html", "htm", "xhtml", "shtml", "mhtml", "mht",
    "svg", "svgz", "xml", "xsl", "xslt",
    "js", "mjs", "cjs", "pdf",
)

internal data class SafeRawAssetHeaders(
    val contentType: ContentType,
    val forceAttachment: Boolean,
)

// 对齐 Rust `routes/files.rs:resolve_safe_raw_file_headers`：
// 将脚本化/主动/PDF/未知或兜底二进制流降级为 `application/octet-stream` + `Content-Disposition: attachment`，
// 同时保留安全内联媒体类型（image/png、image/jpeg、video/mp4 等）。
internal fun resolveSafeRawFileHeaders(
    rawMime: String?,
    fileName: String? = null,
): SafeRawAssetHeaders {
    val ext = extractExtension(fileName)
    val base = rawMime?.substringBefore(';')?.trim().orEmpty()
    val lc = base.lowercase()
    val forceDownload = ext in FORCED_DOWNLOAD_EXTENSIONS ||
        base.isEmpty() ||
        lc == "application/pdf" ||
        lc == "application/octet-stream" ||
        lc.contains("html") ||
        lc.contains("svg") ||
        lc.contains("xml") ||
        lc.contains("script")
    if (forceDownload) {
        return SafeRawAssetHeaders(ContentType.Application.OctetStream, forceAttachment = true)
    }
    val parsed = runCatching { ContentType.parse(base) }.getOrNull()
        ?: return SafeRawAssetHeaders(ContentType.Application.OctetStream, forceAttachment = true)
    return SafeRawAssetHeaders(
        contentType = ContentType(parsed.contentType.lowercase(), parsed.contentSubtype.lowercase()),
        forceAttachment = false,
    )
}

internal fun resolvePluginUiAssetContentType(fileName: String): ContentType = when (extractExtension(fileName)) {
    "html", "htm" -> ContentType.Text.Html.withCharset(Charsets.UTF_8)
    "js", "mjs" -> ContentType.Application.JavaScript.withCharset(Charsets.UTF_8)
    "css" -> ContentType.Text.CSS.withCharset(Charsets.UTF_8)
    "json" -> ContentType.Application.Json.withCharset(Charsets.UTF_8)
    "svg" -> ContentType.Image.SVG
    "png" -> ContentType.Image.PNG
    "jpg", "jpeg" -> ContentType.Image.JPEG
    "webp" -> ContentType("image", "webp")
    "gif" -> ContentType.Image.GIF
    else -> ContentType.Application.OctetStream
}

internal fun ApplicationCall.applyRawFileSecurityHeaders(forceAttachment: Boolean) {
    response.header("X-Content-Type-Options", "nosniff")
    response.header("Content-Security-Policy", FILE_RAW_CSP_HEADER)
    if (forceAttachment) {
        response.header(HttpHeaders.ContentDisposition, "attachment")
    }
}

internal fun ApplicationCall.applyPluginUiAssetSecurityHeaders() {
    response.header("X-Content-Type-Options", "nosniff")
    response.header("Content-Security-Policy", PLUGIN_UI_ASSET_CSP_HEADER)
}

private fun extractExtension(fileName: String?): String {
    val clean = fileName?.substringAfterLast('/')?.substringAfterLast('\\')?.trim()?.trimEnd('.', ' ').orEmpty()
    val dot = clean.lastIndexOf('.')
    if (dot < 0 || dot == clean.lastIndex) return ""
    return clean.substring(dot + 1).lowercase()
}
