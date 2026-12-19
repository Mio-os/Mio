package com.mine.mio.core.server.routes

import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.attachment.LocalPathSecurity
import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.domain.repository.LibraryImageReferencePrefix
import com.mine.mio.core.domain.repository.MediaReferencePrefix
import com.mine.mio.core.server.MioServerServices
import com.mine.mio.core.server.ServerAuth
import com.mine.mio.core.server.ServerEventBus
import com.mine.mio.core.server.api.ApiErrorCodes
import com.mine.mio.core.server.api.BoolResponseDto
import com.mine.mio.core.server.api.CloudOutputDto
import com.mine.mio.core.server.api.ConnectR2Dto
import com.mine.mio.core.server.api.GalleryImageStorageDto
import com.mine.mio.core.server.api.IdListDto
import com.mine.mio.core.server.api.IntValueDto
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.MediaImageEntryDto
import com.mine.mio.core.server.api.MediaImageInfoDto
import com.mine.mio.core.server.api.MediaPublishCreationDto
import com.mine.mio.core.server.api.MediaSettingsDto
import com.mine.mio.core.server.api.MediaUploadDto
import com.mine.mio.core.server.api.MediaUploadResponseDto
import com.mine.mio.core.server.api.ServerProtocol
import com.mine.mio.core.server.api.SignedMediaUrlDto
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondOutputStream
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import java.io.File
import java.io.RandomAccessFile
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

private const val MEDIA_SIGN_TTL_SEC = 300L
private const val MEDIA_CONTENT_CSP = "default-src 'none'; sandbox"
private val SAFE_INLINE_IMAGE_SUBTYPES = setOf("png", "jpeg", "webp", "gif", "avif", "bmp")
private val SAFE_MEDIA_SUBTYPE_REGEX = Regex("^[a-z0-9][a-z0-9.+-]{0,63}$")

private data class SafeMediaContentType(
    val contentType: ContentType,
    val forceAttachment: Boolean,
)

internal fun resolveSafeMediaContentType(rawMime: String?): Pair<ContentType, Boolean> {
    val safe = classifySafeMediaContentType(rawMime)
    return safe.contentType to safe.forceAttachment
}

private fun classifySafeMediaContentType(rawMime: String?): SafeMediaContentType {
    val parsed = rawMime?.trim()?.takeIf { it.isNotEmpty() }
        ?.let { runCatching { ContentType.parse(it) }.getOrNull() }
        ?: return SafeMediaContentType(ContentType.Application.OctetStream, forceAttachment = true)
    val type = parsed.contentType.lowercase()
    val subtype = parsed.contentSubtype.lowercase()
    val allowedInline = when (type) {
        "image" -> subtype in SAFE_INLINE_IMAGE_SUBTYPES
        "video", "audio" -> SAFE_MEDIA_SUBTYPE_REGEX.matches(subtype) &&
            !subtype.contains("xml") &&
            !subtype.contains("html") &&
            !subtype.contains("script")
        else -> false
    }
    return if (allowedInline) {
        SafeMediaContentType(ContentType(type, subtype), forceAttachment = false)
    } else {
        SafeMediaContentType(ContentType.Application.OctetStream, forceAttachment = true)
    }
}

internal fun Route.installMediaRoutes(
    services: MioServerServices,
    auth: ServerAuth,
    eventBus: ServerEventBus,
) {
    route("/media") {
        get("/images") {
            val repo = services.media ?: return@get call.respondNotImplemented("media")
            val list = repo.images().first().map {
                MediaImageEntryDto(
                    reference = it.reference,
                    time = it.time,
                    width = it.size?.width,
                    height = it.size?.height,
                    creation = it.creation,
                )
            }
            call.respond(list)
        }
        get("/settings") {
            val repo = services.media ?: return@get call.respondNotImplemented("media")
            val s = repo.settings.value
            call.respond(MediaSettingsDto(s.cloudOutput, s.r2Endpoint, s.r2Bucket, s.connected))
        }
        put("/settings/r2") {
            val repo = services.media ?: return@put call.respondNotImplemented("media")
            val body = call.receive<ConnectR2Dto>()
            try {
                repo.connectR2(body.endpoint, body.bucket, body.accessKey, body.secret)
                eventBus.invalidate(InvalidateScopes.MEDIA)
                val s = repo.settings.value
                call.respond(MediaSettingsDto(s.cloudOutput, s.r2Endpoint, s.r2Bucket, s.connected))
            } catch (e: Exception) {
                call.respondError(HttpStatusCode.BadRequest, ApiErrorCodes.BAD_REQUEST, e.message ?: "连接 R2 失败")
            }
        }
        post("/settings/test") {
            val repo = services.media ?: return@post call.respondNotImplemented("media")
            try {
                repo.testConnection()
                call.respond(BoolResponseDto(true))
            } catch (e: Exception) {
                call.respondError(HttpStatusCode.BadRequest, ApiErrorCodes.BAD_REQUEST, e.message ?: "测试 R2 连接失败")
            }
        }
        patch("/settings/cloud-output") {
            val repo = services.media ?: return@patch call.respondNotImplemented("media")
            val body = call.receive<CloudOutputDto>()
            try {
                repo.setCloudOutput(body.enabled)
                eventBus.invalidate(InvalidateScopes.MEDIA)
                val s = repo.settings.value
                call.respond(MediaSettingsDto(s.cloudOutput, s.r2Endpoint, s.r2Bucket, s.connected))
            } catch (e: Exception) {
                call.respondError(HttpStatusCode.BadRequest, ApiErrorCodes.BAD_REQUEST, e.message ?: "更新云端输出失败")
            }
        }
        get("/images/storage") {
            val repo = services.media ?: return@get call.respondNotImplemented("media")
            val storage = repo.observeImageStorage().first()
            call.respond(GalleryImageStorageDto(storage.count, storage.localBytes))
        }
        get("/images/info") {
            val repo = services.media ?: return@get call.respondNotImplemented("media")
            val ref = call.request.queryParameters["ref"]?.takeIf { it.isNotBlank() }
                ?: return@get call.respondError(HttpStatusCode.BadRequest, ApiErrorCodes.BAD_REQUEST, "Missing query param 'ref'")
            if (!call.ensureSafeMediaRef(ref, services)) return@get
            val info = repo.imageInfo(ref)
            if (info.localFile != null && !isSafeResolvedMediaFile(info.localFile!!, mediaAllowedRoots(services.userProfileAvatarDir))) {
                return@get call.respondError(HttpStatusCode.Forbidden, ERROR_CODE_FORBIDDEN, "Media path outside allowed directories")
            }
            call.respond(
                MediaImageInfoDto(
                    title = info.title,
                    sha256 = info.sha256,
                    mime = info.mime,
                    sizeBytes = info.sizeBytes,
                    width = info.width,
                    height = info.height,
                    time = info.time,
                    description = info.description,
                    hasCloudObject = info.hasCloudObject,
                    sourceUrl = info.sourceUrl,
                    deleted = info.deleted,
                    originalFileName = info.originalFileName,
                ),
            )
        }
        post("/images/delete") {
            val repo = services.media ?: return@post call.respondNotImplemented("media")
            val body = call.receive<IdListDto>()
            val deleted = repo.deleteImages(body.ids.toSet())
            eventBus.invalidate(InvalidateScopes.MEDIA)
            call.respond(IntValueDto(deleted))
        }
        post("/upload") {
            val repo = services.media ?: return@post call.respondNotImplemented("media")
            val body = call.receive<MediaUploadDto>()
            val bytes = call.decodeBase64OrBadRequest(body.base64, "base64") ?: return@post
            val reference = repo.importImage(ImageBytes { it.write(bytes) }, body.name)
            eventBus.invalidate(InvalidateScopes.MEDIA, reference)
            val signed = buildSignedMediaPath(auth, reference)
            call.respond(HttpStatusCode.Created, MediaUploadResponseDto(reference = reference, signedPath = signed.path))
        }
        post("/creations") {
            val repo = services.media ?: return@post call.respondNotImplemented("media")
            val body = call.receive<MediaPublishCreationDto>()
            val bytes = call.decodeBase64OrBadRequest(body.base64, "base64") ?: return@post
            val stored = repo.publishCreation(ImageBytes { it.write(bytes) }, body.source)
            eventBus.invalidate(InvalidateScopes.MEDIA, stored.reference)
            val signed = buildSignedMediaPath(auth, stored.reference)
            call.respond(HttpStatusCode.Created, MediaUploadResponseDto(reference = stored.reference, signedPath = signed.path))
        }
        get("/sign") {
            val ref = call.request.queryParameters["ref"]?.takeIf { it.isNotBlank() }
                ?: return@get call.respondError(HttpStatusCode.BadRequest, ApiErrorCodes.BAD_REQUEST, "Missing query param 'ref'")
            if (!call.ensureSafeMediaRef(ref, services, forSigning = true)) return@get
            call.respond(buildSignedMediaPath(auth, ref))
        }
        get("/content") {
            val repo = services.media ?: return@get call.respondNotImplemented("media")
            val ref = call.request.queryParameters["ref"]?.takeIf { it.isNotBlank() }
                ?: return@get call.respondError(HttpStatusCode.BadRequest, ApiErrorCodes.BAD_REQUEST, "Missing query param 'ref'")
            if (!call.ensureSafeMediaRef(ref, services)) return@get
            val file = repo.localCopy(ref)?.takeIf { it.isFile }
                ?: return@get call.respondNotFound("Media '$ref' not found")
            if (!isSafeResolvedMediaFile(file, mediaAllowedRoots(services.userProfileAvatarDir))) {
                return@get call.respondError(HttpStatusCode.Forbidden, ERROR_CODE_FORBIDDEN, "Media path outside allowed directories")
            }
            val info = runCatching { repo.imageInfo(ref) }.getOrNull()
            val resolved = classifySafeMediaContentType(info?.mime)
            val contentType = resolved.contentType
            val totalLen = file.length()
            val etag = "\"${file.lastModified()}-$totalLen\""
            call.response.header(HttpHeaders.AcceptRanges, "bytes")
            call.response.header(HttpHeaders.ETag, etag)
            call.response.header("X-Content-Type-Options", "nosniff")
            call.response.header("Content-Security-Policy", MEDIA_CONTENT_CSP)
            if (resolved.forceAttachment) {
                call.response.header(HttpHeaders.ContentDisposition, "attachment")
            }
            if (call.request.headers[HttpHeaders.IfNoneMatch] == etag) {
                call.respond(HttpStatusCode.NotModified)
                return@get
            }

            val rangeHeader = call.request.headers[HttpHeaders.Range]
            if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                val range = parseSingleByteRange(rangeHeader, totalLen)
                if (range == null) {
                    call.response.header(HttpHeaders.ContentRange, "bytes */$totalLen")
                    call.respond(HttpStatusCode.RequestedRangeNotSatisfiable)
                    return@get
                }
                val (start, end) = range
                val length = end - start + 1
                call.response.header(HttpHeaders.ContentRange, "bytes $start-$end/$totalLen")
                call.response.header(HttpHeaders.ContentLength, length.toString())
                call.respondOutputStream(contentType, HttpStatusCode.PartialContent) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        RandomAccessFile(file, "r").use { raf ->
                            raf.seek(start)
                            val buf = ByteArray(16 * 1024)
                            var remaining = length
                            while (remaining > 0L) {
                                val read = raf.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                                if (read <= 0) break
                                write(buf, 0, read)
                                remaining -= read
                            }
                        }
                    }
                }
            } else {
                call.response.header(HttpHeaders.ContentLength, totalLen.toString())
                call.respondOutputStream(contentType, HttpStatusCode.OK) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        file.inputStream().use { it.copyTo(this@respondOutputStream, 16 * 1024) }
                    }
                }
            }
        }
    }
}

private fun buildSignedMediaPath(auth: ServerAuth, ref: String): SignedMediaUrlDto {
    val exp = (System.currentTimeMillis() / 1000L) + MEDIA_SIGN_TTL_SEC
    val sig = auth.signMediaToken(ref, exp)
    val encodedRef = URLEncoder.encode(ref, "UTF-8")
    val encodedSig = URLEncoder.encode(sig, "UTF-8")
    return SignedMediaUrlDto(
        path = "${ServerProtocol.API_PREFIX}/media/content?ref=$encodedRef&sig=$encodedSig",
        expiresAtEpochSec = exp,
    )
}

internal fun parseSingleByteRange(header: String, totalLength: Long): Pair<Long, Long>? {
    if (totalLength <= 0L) return null
    val spec = header.removePrefix("bytes=").substringBefore(',').trim()
    val dash = spec.indexOf('-')
    if (dash < 0) return null
    val startStr = spec.substring(0, dash).trim()
    val endStr = spec.substring(dash + 1).trim()
    val start: Long
    val end: Long
    if (startStr.isEmpty()) {
        val suffix = endStr.toLongOrNull() ?: return null
        if (suffix <= 0L) return null
        start = (totalLength - suffix).coerceAtLeast(0L)
        end = totalLength - 1L
    } else {
        start = startStr.toLongOrNull() ?: return null
        end = if (endStr.isEmpty()) totalLength - 1L else (endStr.toLongOrNull() ?: return null).coerceAtMost(totalLength - 1L)
    }
    return if (start in 0L..end && end < totalLength) start to end else null
}

private suspend fun io.ktor.server.application.ApplicationCall.ensureSafeMediaRef(
    ref: String,
    services: MioServerServices,
    forSigning: Boolean = false,
): Boolean {
    val trimmed = ref.trim()
    if (trimmed.isEmpty() || LocalPathSecurity.hasUnsafeUncOrDevicePrefix(trimmed)) {
        respondError(HttpStatusCode.Forbidden, ERROR_CODE_FORBIDDEN, "Unsafe media reference")
        return false
    }
    if (trimmed.startsWith(LibraryImageReferencePrefix) || trimmed.startsWith(MediaReferencePrefix)) {
        val tail = trimmed.substringAfter("://")
        if ('\\' in tail || ':' in tail || tail.split('/').any { it == ".." }) {
            respondError(HttpStatusCode.Forbidden, ERROR_CODE_FORBIDDEN, "Unsafe media reference")
            return false
        }
        return true
    }
    if (trimmed.startsWith("https://", ignoreCase = true) || trimmed.startsWith("http://", ignoreCase = true)) {
        return true
    }
    val allowedRoots = mediaAllowedRoots(services.userProfileAvatarDir)
    val looksLikePath = trimmed.startsWith("file:", ignoreCase = true) ||
        trimmed.startsWith("/") ||
        LocalPathSecurity.isWindowsDrivePath(trimmed) ||
        '/' in trimmed ||
        '\\' in trimmed ||
        ':' in trimmed
    if (!looksLikePath) {
        if (LocalPathSecurity.isDeniedInternalAssetName(trimmed)) {
            respondError(HttpStatusCode.Forbidden, ERROR_CODE_FORBIDDEN, "Access to internal media file denied")
            return false
        }
        return true
    }
    if (!trimmed.startsWith("file:", ignoreCase = true)) {
        if (LocalPathSecurity.hasNtfsAdsColon(trimmed) || '\\' in trimmed || trimmed.split('/').any { it == ".." }) {
            respondError(HttpStatusCode.Forbidden, ERROR_CODE_FORBIDDEN, "Unsafe media path reference")
            return false
        }
        val leaf = trimmed.substringAfterLast('/')
        if (leaf.startsWith(".") || LocalPathSecurity.isDeniedInternalAssetName(leaf)) {
            respondError(HttpStatusCode.Forbidden, ERROR_CODE_FORBIDDEN, "Access to internal media file denied")
            return false
        }
    }
    val ok = withContext(Dispatchers.IO) {
        validateLocalMediaPathRef(trimmed, allowedRoots, services, forSigning)
    }
    if (!ok) {
        respondError(HttpStatusCode.Forbidden, ERROR_CODE_FORBIDDEN, "Media path outside allowed directories")
        return false
    }
    return true
}

private suspend fun validateLocalMediaPathRef(
    trimmed: String,
    allowedRoots: List<File>,
    services: MioServerServices,
    forSigning: Boolean,
): Boolean {
    if (trimmed.startsWith("file:", ignoreCase = true)) {
        val parsed = LocalPathSecurity.parseSafeLocalFile(trimmed) ?: return false
        if (LocalPathSecurity.isDeniedInternalAssetName(parsed.name)) return false
        if (allowedRoots.isNotEmpty()) {
            val check = resolveContainedAssetFile(trimmed, allowedRoots)
            return when (check) {
                is AvatarPathCheck.Allowed -> !isInsideHiddenUploadSegment(check.file, allowedRoots)
                AvatarPathCheck.Missing -> !forSigning
                AvatarPathCheck.Forbidden -> false
            }
        }
        val local = services.media?.localCopy(trimmed) ?: return false
        return isSafeResolvedMediaFile(local, allowedRoots)
    }
    if (trimmed.startsWith("/") || LocalPathSecurity.isWindowsDrivePath(trimmed)) {
        if (allowedRoots.isEmpty()) return false
        val check = resolveContainedAssetFile(trimmed, allowedRoots)
        return check is AvatarPathCheck.Allowed && !isInsideHiddenUploadSegment(check.file, allowedRoots)
    }
    // 相对路径（如 media/r2_settings.json 或 upload/sub/a.png）：仅允许显式落于受控根内的非敏感文件
    val dataDir = services.userProfileAvatarDir?.parentFile
    if (dataDir != null && allowedRoots.isNotEmpty()) {
        val candidate = File(dataDir, trimmed)
        val check = resolveContainedAssetFile(candidate.path, allowedRoots)
        return check is AvatarPathCheck.Allowed && !isInsideHiddenUploadSegment(check.file, allowedRoots)
    }
    val local = services.media?.localCopy(trimmed) ?: return false
    return isSafeResolvedMediaFile(local, allowedRoots)
}

private suspend fun isSafeResolvedMediaFile(file: File, allowedRoots: List<File>): Boolean =
    withContext(Dispatchers.IO) {
        val path = runCatching { file.toPath() }.getOrNull() ?: return@withContext false
        if (LocalPathSecurity.hasUncPathRoot(path) || LocalPathSecurity.hasNtfsAdsColon(path)) {
            return@withContext false
        }
        val real = runCatching { path.toRealPath() }.getOrNull() ?: return@withContext false
        if (LocalPathSecurity.hasNtfsAdsColon(real) || LocalPathSecurity.isDeniedInternalAssetFile(real)) {
            return@withContext false
        }
        if (allowedRoots.isEmpty()) return@withContext true
        val realRoots = allowedRoots.mapNotNull { root ->
            runCatching { root.toPath().toRealPath() }.getOrNull()
        }
        val matched = realRoots.firstOrNull { root -> real.startsWith(root) && real != root }
            ?: return@withContext false
        val rel = matched.relativize(real)
        for (i in 0 until rel.nameCount) {
            val seg = rel.getName(i).toString()
            if (i < rel.nameCount - 1 && seg == AttachmentRepository.ImageDraftDirName) continue
            if (seg.startsWith(".")) return@withContext false
        }
        true
    }

private fun isInsideHiddenUploadSegment(file: File, allowedRoots: List<File>): Boolean {
    val real = runCatching { file.toPath().toRealPath() }.getOrNull() ?: return true
    val matched = allowedRoots.mapNotNull { r -> runCatching { r.toPath().toRealPath() }.getOrNull() }
        .firstOrNull { root -> real.startsWith(root) && real != root }
        ?: return true
    val rel = matched.relativize(real)
    for (i in 0 until rel.nameCount) {
        val seg = rel.getName(i).toString()
        if (i < rel.nameCount - 1 && seg == AttachmentRepository.ImageDraftDirName) continue
        if (seg.startsWith(".")) return true
    }
    return false
}
