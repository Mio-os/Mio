package com.mine.mio.core.server.routes

import com.mine.mio.core.domain.attachment.LocalPathSecurity
import com.mine.mio.core.model.NODE_FILE_READ_MAX_BYTES
import com.mine.mio.core.server.MioServerServices
import com.mine.mio.core.server.api.ApiErrorCodes
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondOutputStream
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import java.io.RandomAccessFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val FILE_STREAM_BUFFER_BYTES = 64 * 1024

// 统一节点受控文件访问路由（/api/v1/files）：
// - stat / text / raw 三段分工，二进制与大文件严格走 64KB 流式输出 + ETag 304 + Range 206，不把整文件拉进内存。
internal fun Route.installFileRoutes(services: MioServerServices) {
    route("/files") {
        get("/stat") {
            val repo = services.nodeFiles ?: return@get call.respondNotImplemented("nodeFiles")
            val path = call.request.queryParameters["path"]?.takeIf { it.isNotBlank() }
                ?: return@get call.respondError(HttpStatusCode.BadRequest, ApiErrorCodes.BAD_REQUEST, "Missing query param 'path'")
            if (isUnsafeNodeFileParam(path)) {
                return@get call.respondError(HttpStatusCode.Forbidden, ERROR_CODE_FORBIDDEN, "Unsafe file path")
            }
            val stat = repo.stat(path) ?: return@get call.respondNotFound("File not accessible: $path")
            call.respond(stat)
        }
        get("/text") {
            val repo = services.nodeFiles ?: return@get call.respondNotImplemented("nodeFiles")
            val path = call.request.queryParameters["path"]?.takeIf { it.isNotBlank() }
                ?: return@get call.respondError(HttpStatusCode.BadRequest, ApiErrorCodes.BAD_REQUEST, "Missing query param 'path'")
            if (isUnsafeNodeFileParam(path)) {
                return@get call.respondError(HttpStatusCode.Forbidden, ERROR_CODE_FORBIDDEN, "Unsafe file path")
            }
            val maxBytes = (call.request.queryParameters["maxBytes"]?.toIntOrNull()?.takeIf { it > 0 } ?: NODE_FILE_READ_MAX_BYTES)
                .coerceAtMost(NODE_FILE_READ_MAX_BYTES)
            val text = repo.readText(path, maxBytes) ?: return@get call.respondNotFound("Text file not accessible: $path")
            call.respond(text)
        }
        get("/raw") {
            val repo = services.nodeFiles ?: return@get call.respondNotImplemented("nodeFiles")
            val path = call.request.queryParameters["path"]?.takeIf { it.isNotBlank() }
                ?: return@get call.respondError(HttpStatusCode.BadRequest, ApiErrorCodes.BAD_REQUEST, "Missing query param 'path'")
            if (isUnsafeNodeFileParam(path)) {
                return@get call.respondError(HttpStatusCode.Forbidden, ERROR_CODE_FORBIDDEN, "Unsafe file path")
            }
            val file = repo.openLocalCopy(path)?.takeIf { it.isFile }
                ?: return@get call.respondNotFound("File not accessible: $path")
            val stat = repo.stat(path)
            val safe = resolveSafeRawFileHeaders(stat?.mimeType, stat?.name?.takeIf { it.isNotBlank() } ?: file.name)
            val contentType = safe.contentType
            val totalLen = file.length()
            val etag = stat?.etag?.takeIf { it.isNotBlank() } ?: "\"${file.lastModified()}-$totalLen\""
            call.response.header("X-Content-Type-Options", "nosniff")
            call.response.header("Content-Security-Policy", FILE_RAW_CSP_HEADER)
            call.response.header(HttpHeaders.AcceptRanges, "bytes")
            call.response.header(HttpHeaders.ETag, etag)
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
                if (safe.forceAttachment) {
                    call.response.header(HttpHeaders.ContentDisposition, "attachment")
                }
                call.response.header(HttpHeaders.ContentRange, "bytes $start-$end/$totalLen")
                call.response.header(HttpHeaders.ContentLength, length.toString())
                call.respondOutputStream(contentType, HttpStatusCode.PartialContent) {
                    withContext(Dispatchers.IO) {
                        RandomAccessFile(file, "r").use { raf ->
                            raf.seek(start)
                            val buf = ByteArray(FILE_STREAM_BUFFER_BYTES)
                            var remaining = length
                            while (remaining > 0) {
                                val read = raf.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                                if (read <= 0) break
                                write(buf, 0, read)
                                remaining -= read
                            }
                            flush()
                        }
                    }
                }
            } else {
                if (safe.forceAttachment) {
                    call.response.header(HttpHeaders.ContentDisposition, "attachment")
                }
                call.response.header(HttpHeaders.ContentLength, totalLen.toString())
                call.respondOutputStream(contentType, HttpStatusCode.OK) {
                    withContext(Dispatchers.IO) {
                        file.inputStream().use { input ->
                            val buf = ByteArray(FILE_STREAM_BUFFER_BYTES)
                            while (true) {
                                val read = input.read(buf)
                                if (read <= 0) break
                                write(buf, 0, read)
                            }
                            flush()
                        }
                    }
                }
            }
        }
    }
}

private fun isUnsafeNodeFileParam(path: String): Boolean {
    val trimmed = path.trim()
    if (LocalPathSecurity.hasUnsafeUncOrDevicePrefix(trimmed)) return true
    if (!trimmed.startsWith("file:", ignoreCase = true) && LocalPathSecurity.hasNtfsAdsColon(trimmed)) return true
    return false
}
