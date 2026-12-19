package com.mine.mio.core.server.routes

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.withCharset
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.contentLength
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path

internal const val FILE_RAW_CSP_HEADER = "default-src 'none'; sandbox"
internal const val PLUGIN_UI_ASSET_CSP_HEADER = "sandbox allow-scripts allow-forms"
internal const val ERROR_CODE_FORBIDDEN = "FORBIDDEN"
internal const val ERROR_CODE_PAYLOAD_TOO_LARGE = "PAYLOAD_TOO_LARGE"
internal const val AVATAR_OUTSIDE_ALLOWED_MESSAGE = "Avatar path outside allowed asset directories"
internal const val AVATAR_ASSET_TOO_LARGE_MESSAGE = "Avatar asset exceeds maximum size (10 MiB)"
internal const val MAX_AVATAR_UPLOAD_BYTES = 10 * 1024 * 1024

internal sealed interface AvatarPathCheck {
    data class Allowed(val file: File) : AvatarPathCheck
    data object Missing : AvatarPathCheck
    data object Forbidden : AvatarPathCheck
}

internal sealed interface BoundedReadResult {
    data class Ok(val bytes: ByteArray) : BoundedReadResult
    data object TooLarge : BoundedReadResult
}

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

internal fun assistantAvatarAllowedRoots(userProfileAvatarDir: File?): List<File> {
    val dataDir = userProfileAvatarDir?.parentFile
    return if (dataDir != null) {
        listOf(
            File(dataDir, "assistant_assets"),
            File(dataDir, "avatars"),
            File(dataDir, "media"),
            userProfileAvatarDir,
        ).distinctBy { it.path }
    } else {
        listOf(File(System.getProperty("java.io.tmpdir"), "mio-assistant-assets"))
    }
}

internal fun userProfileAvatarAllowedRoots(userProfileAvatarDir: File?): List<File> {
    if (userProfileAvatarDir == null) {
        return listOf(File(System.getProperty("java.io.tmpdir"), "mio-avatars"))
    }
    val parent = userProfileAvatarDir.parentFile
    return buildList {
        add(userProfileAvatarDir)
        if (parent != null) {
            add(File(parent, "avatars"))
            add(File(parent, "media"))
        }
    }.distinctBy { it.path }
}

private val DENIED_INTERNAL_ASSET_FILENAMES = setOf(
    "r2_settings.json",
    "index.json",
    "web_auth.json",
    "state.json",
    "enabled.json",
    "ui_enabled.json",
    "server_settings.json",
    "comfy_jobs.json",
    "comfy_jobs_meta.json",
    "video_tasks.json",
    "server.json",
    "trusted_workspace_hooks.json",
    "creation_tasks.json",
    "voice_profiles.json",
    "image_profiles.json",
    "video_profiles.json",
)

private val DENIED_INTERNAL_ASSET_SUFFIXES = listOf(
    ".db",
    ".db-wal",
    ".db-shm",
    ".db-journal",
    ".sqlite",
    ".sqlite3",
    ".key",
    ".pem",
    ".p12",
    ".jks",
    ".keystore",
    ".dpapi",
    ".tmp",
    ".env",
)

// 统一基于 Path.toRealPath() 的资产目录收口校验：穿透符号链接与 Windows NTFS 目录联接，
// 在任何磁盘解析前拦截 UNC/网络路径与 NTFS ADS，并在解析后拒绝越界路径及敏感内部文件（对齐 Rust routes/files.rs）。
internal fun resolveContainedAssetFile(
    rawPath: String,
    allowedRoots: List<File>,
): AvatarPathCheck {
    val trimmed = rawPath.trim()
    if (trimmed.isEmpty()) return AvatarPathCheck.Missing
    if (trimmed.indexOf('\u0000') >= 0) return AvatarPathCheck.Forbidden
    if (trimmed.startsWith("\\\\") || trimmed.startsWith("//")) return AvatarPathCheck.Forbidden
    val candidateFile = parseLocalAssetFile(trimmed) ?: return AvatarPathCheck.Forbidden
    val candidatePath = runCatching { candidateFile.toPath() }.getOrNull() ?: return AvatarPathCheck.Forbidden
    val rootStr = candidatePath.root?.toString()
    if (rootStr != null && (rootStr.startsWith("\\\\") || rootStr.startsWith("//"))) {
        return AvatarPathCheck.Forbidden
    }
    if (hasNtfsAdsColon(candidatePath)) return AvatarPathCheck.Forbidden

    val resolved = try {
        candidatePath.toRealPath()
    } catch (_: NoSuchFileException) {
        if (Files.isSymbolicLink(candidatePath)) return AvatarPathCheck.Forbidden
        val normalized = runCatching { candidatePath.toAbsolutePath().normalize() }.getOrNull()
            ?: return AvatarPathCheck.Forbidden
        return if (isPathUnderAnyRoot(normalized, allowedRoots)) {
            AvatarPathCheck.Missing
        } else {
            AvatarPathCheck.Forbidden
        }
    } catch (_: Exception) {
        return AvatarPathCheck.Forbidden
    }

    if (hasNtfsAdsColon(resolved) || isDeniedInternalAssetFile(resolved)) return AvatarPathCheck.Forbidden
    val allowedRealRoots = allowedRoots.mapNotNull { root ->
        runCatching { root.toPath().toRealPath() }.getOrNull()
    }
    val inAllowed = allowedRealRoots.any { root -> resolved.startsWith(root) && resolved != root }
    if (!inAllowed) return AvatarPathCheck.Forbidden
    if (!Files.isRegularFile(resolved)) return AvatarPathCheck.Missing
    return AvatarPathCheck.Allowed(resolved.toFile())
}

internal fun isDeniedInternalAssetFile(path: Path): Boolean {
    if (hasNtfsAdsColon(path)) return true
    val rawName = path.fileName?.toString() ?: return true
    val clean = rawName.trim().trimEnd('.', ' ').lowercase()
    if (clean.isEmpty()) return true
    if (clean in DENIED_INTERNAL_ASSET_FILENAMES) return true
    if (clean.startsWith(".env.")) return true
    return DENIED_INTERNAL_ASSET_SUFFIXES.any { clean.endsWith(it) }
}

// 严格按完整图片魔数识别（8 字节 PNG / 3 字节 JPEG / GIF87a|GIF89a / RIFF....WEBP），其余一律降级为附件下载。
internal fun detectImageAvatarContentType(bytes: ByteArray): ContentType? {
    if (bytes.size >= 8 &&
        bytes[0] == 0x89.toByte() &&
        bytes[1] == 0x50.toByte() &&
        bytes[2] == 0x4E.toByte() &&
        bytes[3] == 0x47.toByte() &&
        bytes[4] == 0x0D.toByte() &&
        bytes[5] == 0x0A.toByte() &&
        bytes[6] == 0x1A.toByte() &&
        bytes[7] == 0x0A.toByte()
    ) {
        return ContentType.Image.PNG
    }
    if (bytes.size >= 3 &&
        bytes[0] == 0xFF.toByte() &&
        bytes[1] == 0xD8.toByte() &&
        bytes[2] == 0xFF.toByte()
    ) {
        return ContentType.Image.JPEG
    }
    if (bytes.size >= 6 &&
        bytes[0] == 'G'.code.toByte() &&
        bytes[1] == 'I'.code.toByte() &&
        bytes[2] == 'F'.code.toByte() &&
        bytes[3] == '8'.code.toByte() &&
        (bytes[4] == '7'.code.toByte() || bytes[4] == '9'.code.toByte()) &&
        bytes[5] == 'a'.code.toByte()
    ) {
        return ContentType.Image.GIF
    }
    if (bytes.size >= 12 &&
        bytes[0] == 'R'.code.toByte() &&
        bytes[1] == 'I'.code.toByte() &&
        bytes[2] == 'F'.code.toByte() &&
        bytes[3] == 'F'.code.toByte() &&
        bytes[8] == 'W'.code.toByte() &&
        bytes[9] == 'E'.code.toByte() &&
        bytes[10] == 'B'.code.toByte() &&
        bytes[11] == 'P'.code.toByte()
    ) {
        return ContentType("image", "webp")
    }
    return null
}

internal fun resolveSafeImageAvatarHeaders(bytes: ByteArray): SafeRawAssetHeaders {
    val detected = detectImageAvatarContentType(bytes)
    return if (detected != null) {
        SafeRawAssetHeaders(detected, forceAttachment = false)
    } else {
        SafeRawAssetHeaders(ContentType.Application.OctetStream, forceAttachment = true)
    }
}

// 有界磁盘读取：先验 file.length()，再以 FileInputStream 分块最多读取 maxBytes + 1 字节，超限返回 null 防止 OOM。
internal fun readFileBytesBounded(
    file: File,
    maxBytes: Int = MAX_AVATAR_UPLOAD_BYTES,
): ByteArray? {
    if (maxBytes < 0) return null
    val limit = maxBytes.toLong()
    val declaredLen = file.length()
    if (declaredLen > limit) return null
    val initialCap = minOf(declaredLen.coerceAtLeast(0L), 64L * 1024L).toInt()
    val out = ByteArrayOutputStream(initialCap)
    val buf = ByteArray(64 * 1024)
    var total = 0L
    FileInputStream(file).use { input ->
        while (true) {
            val remaining = (limit - total) + 1L
            val toRead = minOf(buf.size.toLong(), remaining).toInt()
            val read = input.read(buf, 0, toRead)
            if (read < 0) break
            total += read
            if (total > limit) return null
            out.write(buf, 0, read)
        }
    }
    return out.toByteArray()
}

// 有界流式读取上传字节：最多读取 maxBytes + 1 字节即熔断，杜绝无界 toByteArray() 触发 OOM。
internal suspend fun ApplicationCall.readBoundedBytes(
    maxBytes: Int = MAX_AVATAR_UPLOAD_BYTES,
): BoundedReadResult {
    val declared = request.contentLength()
    if (declared != null && declared > maxBytes.toLong()) {
        return BoundedReadResult.TooLarge
    }
    return receiveChannel().readBytesBounded(maxBytes)
}

internal suspend fun ByteReadChannel.readBytesBounded(
    maxBytes: Int = MAX_AVATAR_UPLOAD_BYTES,
): BoundedReadResult {
    if (maxBytes < 0) return BoundedReadResult.TooLarge
    val out = ByteArrayOutputStream()
    val buf = ByteArray(64 * 1024)
    var total = 0L
    val limit = maxBytes.toLong()
    while (true) {
        val remaining = (limit - total) + 1L
        val toRead = minOf(buf.size.toLong(), remaining).toInt()
        val read = readAvailable(buf, 0, toRead)
        if (read < 0) break
        if (read == 0) {
            if (isClosedForRead) break
            if (!awaitContent()) break
            continue
        }
        total += read
        if (total > limit) {
            return BoundedReadResult.TooLarge
        }
        out.write(buf, 0, read)
    }
    return BoundedReadResult.Ok(out.toByteArray())
}

private fun parseLocalAssetFile(raw: String): File? {
    if (!raw.startsWith("file:", ignoreCase = true)) {
        return File(raw)
    }
    val uri = runCatching { URI(raw) }.getOrNull() ?: return null
    if (!uri.rawAuthority.isNullOrEmpty()) return null
    val rawPath = uri.rawPath ?: return null
    if (rawPath.startsWith("//")) return null
    val decodedPath = uri.path ?: return null
    if (decodedPath.startsWith("//") || decodedPath.startsWith("\\\\") || decodedPath.removePrefix("/").startsWith("\\\\")) {
        return null
    }
    val file = runCatching { File(uri) }.getOrNull() ?: return null
    val pathStr = file.path
    if (pathStr.startsWith("\\\\") || pathStr.startsWith("//")) return null
    return file
}

private fun isPathUnderAnyRoot(normalizedCandidate: Path, allowedRoots: List<File>): Boolean =
    allowedRoots.any { root ->
        val normRoot = runCatching { root.toPath().toAbsolutePath().normalize() }.getOrNull()
        val realRoot = runCatching { root.toPath().toRealPath() }.getOrNull()
        (normRoot != null && normalizedCandidate.startsWith(normRoot) && normalizedCandidate != normRoot) ||
            (realRoot != null && normalizedCandidate.startsWith(realRoot) && normalizedCandidate != realRoot)
    }

private fun hasNtfsAdsColon(path: Path): Boolean {
    for (i in 0 until path.nameCount) {
        if (path.getName(i).toString().contains(':')) return true
    }
    return false
}
