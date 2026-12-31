package com.mine.mio.core.container.runtime

import com.mine.mio.core.model.validateHttpUrl
import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

// rootfs 镜像下载器（接口 = 测试缝）：把 url 落到 dest（覆盖）并边下边算 sha256，
// 返回 sha256 全串；失败抛 IOException；isActive false 抛 CancellationException（协作取消）。
interface RootfsDownloader {
    fun download(
        url: String,
        dest: File,
        onProgress: (receivedBytes: Long) -> Unit,
        isActive: () -> Boolean = { true },
    ): String
}

// HttpURLConnection 实现：仅放行 http(s)、手工受控重定向（≤6 跳且禁止 HTTPS→HTTP 降级）、
// 30s 连接 / 60s 读超时、512 MiB 硬体积上限、失败/取消自动清理半成品文件。
class HttpRootfsDownloader : RootfsDownloader {

    override fun download(
        url: String,
        dest: File,
        onProgress: (Long) -> Unit,
        isActive: () -> Boolean,
    ): String {
        var currentUrl = validateUrlOrThrow(url)
        var redirects = 0
        while (true) {
            if (!isActive()) throw CancellationException("rootfs 下载已取消")
            val currentUri = URI(currentUrl)
            val conn = (currentUri.toURL().openConnection() as? HttpURLConnection)
                ?: throw IOException("不支持的协议：$currentUrl")
            try {
                conn.connectTimeout = CONNECT_TIMEOUT_MS
                conn.readTimeout = READ_TIMEOUT_MS
                conn.instanceFollowRedirects = false
                val code = conn.responseCode
                if (code in REDIRECT_CODES) {
                    val location = conn.getHeaderField("Location")?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        ?: throw IOException("重定向缺少 Location：$currentUrl")
                    if (++redirects > MAX_REDIRECTS) {
                        throw IOException("重定向次数超过 $MAX_REDIRECTS 次：$url")
                    }
                    val nextUrl = validateUrlOrThrow(currentUri.resolve(location).toString())
                    if (currentUri.scheme.equals("https", ignoreCase = true) &&
                        URI(nextUrl).scheme.equals("http", ignoreCase = true)
                    ) {
                        throw IOException("已拦截不安全的 HTTPS→HTTP 重定向：$nextUrl")
                    }
                    currentUrl = nextUrl
                    continue
                }
                if (code != HttpURLConnection.HTTP_OK) throw IOException("HTTP $code")
                val digest = MessageDigest.getInstance("SHA-256")
                var total = 0L
                var lastBeat = 0L
                try {
                    dest.parentFile?.mkdirs()
                    conn.inputStream.use { input ->
                        dest.outputStream().use { output ->
                            val buffer = ByteArray(BUFFER_BYTES)
                            while (true) {
                                if (!isActive()) throw CancellationException("rootfs 下载已取消")
                                val read = input.read(buffer)
                                if (read < 0) break
                                total += read
                                if (total > MAX_ROOTFS_BYTES) {
                                    throw IOException("rootfs 镜像超过 ${MAX_ROOTFS_BYTES / (1024 * 1024)} MB 安全上限")
                                }
                                digest.update(buffer, 0, read)
                                output.write(buffer, 0, read)
                                if (total - lastBeat >= PROGRESS_BEAT_BYTES) {
                                    lastBeat = total
                                    onProgress(total)
                                }
                            }
                        }
                    }
                } catch (t: Throwable) {
                    dest.delete()
                    throw t
                }
                onProgress(total)
                return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
            } finally {
                conn.disconnect()
            }
        }
    }

    internal fun validateUrlOrThrow(raw: String): String {
        val err = validateHttpUrl(raw, "rootfs 镜像链接")
        if (err != null) throw IOException(err)
        return raw.trim()
    }

    companion object {
        const val CONNECT_TIMEOUT_MS = 30_000
        const val READ_TIMEOUT_MS = 60_000
        const val PROGRESS_BEAT_BYTES = 512 * 1024L
        const val MAX_ROOTFS_BYTES = 512L * 1024 * 1024
        const val MAX_REDIRECTS = 6
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private const val BUFFER_BYTES = 64 * 1024
    }
}
