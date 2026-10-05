package com.mine.minechat.core.workenv.linuxenv

import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

/**
 * rootfs 镜像下载器（接口 = 测试缝：JVM 单测注入替身跑通安装链，真 HTTP 归 T19 真机验收）。
 * 契约：把 [url] 落到 [dest]（覆盖），**边下边算 sha256**（单遍，不重读）；
 * 返回落地字节的 sha256 十六进制小写全串；网络/HTTP 失败抛 [IOException]；
 * [isActive] false 抛 [CancellationException]（协作取消，每 64KB 一拍）。
 */
interface RootfsDownloader {
    fun download(
        url: String,
        dest: File,
        onProgress: (receivedBytes: Long) -> Unit,
        isActive: () -> Boolean = { true },
    ): String
}

/** HttpURLConnection 实现（M2方案 §3.3：30s 连接 / 60s 读超时，512KB 进度节拍）。 */
class HttpRootfsDownloader : RootfsDownloader {

    override fun download(
        url: String,
        dest: File,
        onProgress: (Long) -> Unit,
        isActive: () -> Boolean,
    ): String {
        val conn = URI(url).toURL().openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.instanceFollowRedirects = true
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) throw IOException("HTTP $code")
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            var lastBeat = 0L
            conn.inputStream.use { input ->
                dest.outputStream().use { output ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    while (true) {
                        if (!isActive()) throw CancellationException("rootfs 下载已取消")
                        val read = input.read(buffer)
                        if (read < 0) break
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                        total += read
                        if (total - lastBeat >= PROGRESS_BEAT_BYTES) {
                            lastBeat = total
                            onProgress(total)
                        }
                    }
                }
            }
            onProgress(total)
            return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        const val CONNECT_TIMEOUT_MS = 30_000
        const val READ_TIMEOUT_MS = 60_000
        const val PROGRESS_BEAT_BYTES = 512 * 1024L
        private const val BUFFER_BYTES = 64 * 1024
    }
}
