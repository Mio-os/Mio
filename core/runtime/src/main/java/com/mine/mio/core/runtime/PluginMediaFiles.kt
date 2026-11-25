package com.mine.mio.core.runtime

import com.mine.mio.core.domain.generation.VideoGenerationService
import com.mine.mio.core.domain.repository.MediaImageDeleted
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.tool.PluginMediaBody
import com.mine.mio.core.domain.tool.PluginMediaFileDto
import java.io.File
import java.io.InterruptedIOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible

internal class PluginMediaFiles(private val media: MediaRepository, private val videos: VideoGenerationService?) {
    private data class Asset(val file: File, val mime: String, val name: String)

    suspend fun info(reference: String): PluginMediaFileDto = withContext(Dispatchers.IO) {
        val asset = resolve(reference)
        val md5 = MessageDigest.getInstance("MD5")
        val sha1 = MessageDigest.getInstance("SHA-1")
        val first = MessageDigest.getInstance("MD5")
        var total = 0L
        asset.file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                checkInterrupted()
                val count = input.read(buffer)
                if (count < 0) break
                md5.update(buffer, 0, count)
                sha1.update(buffer, 0, count)
                val prefixCount = minOf(count.toLong(), (10_002_432L - total).coerceAtLeast(0)).toInt()
                if (prefixCount > 0) first.update(buffer, 0, prefixCount)
                total += count
            }
        }
        PluginMediaFileDto(reference, asset.name, asset.mime, total, md5.hex(), sha1.hex(), first.hex())
    }

    suspend fun digest(reference: String, offset: Long, length: Long): String = withContext(Dispatchers.IO) {
        val source = body(reference, offset, length)
        val md5 = MessageDigest.getInstance("MD5")
        runInterruptible {
            source.writeTo(object : OutputStream() {
                override fun write(value: Int) = md5.update(value.toByte())
                override fun write(buffer: ByteArray, offset: Int, length: Int) = md5.update(buffer, offset, length)
            })
        }
        md5.hex()
    }

    suspend fun body(reference: String, offset: Long, length: Long): PluginMediaBody {
        val file = resolve(reference).file
        require(offset >= 0 && length >= 0 && offset <= file.length() && length <= file.length() - offset) {
            "媒体分片超出原件范围"
        }
        return object : PluginMediaBody {
            override val length = length
            override fun writeTo(destination: OutputStream) {
                RandomAccessFile(file, "r").use { input ->
                    input.seek(offset)
                    val buffer = ByteArray(64 * 1024)
                    var remaining = length
                    while (remaining > 0) {
                        checkInterrupted()
                        val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                        check(count > 0) { "媒体原件在上传期间发生变化" }
                        destination.write(buffer, 0, count)
                        remaining -= count
                    }
                }
            }
        }
    }

    private suspend fun resolve(reference: String): Asset = when {
        reference.startsWith("mio-image://v1/") -> {
            val info = media.imageInfo(reference)
            if (info.deleted) throw MediaImageDeleted()
            val file = requireNotNull(media.localCopy(reference)) { "本地图片原件缺失" }
            require(file.isFile) { "本地图片原件缺失" }
            Asset(file, info.mime ?: "image/png", info.originalFileName ?: info.title.ifBlank { file.name })
        }
        reference.startsWith("mio-video://v1/") -> {
            val service = requireNotNull(videos) { "视频服务不可用" }
            val id = reference.removePrefix("mio-video://v1/")
            val task = requireNotNull(service.tasks.first().find { it.id == id && it.reference == reference }) { "视频作品不存在" }
            val file = requireNotNull(service.file(task)?.takeIf(File::isFile)) { "本地视频原件缺失" }
            Asset(file, "video/mp4", "$id.mp4")
        }
        else -> throw IllegalArgumentException("需要图库或视频作品引用")
    }

    private fun MessageDigest.hex() = digest().joinToString("") { "%02x".format(it) }
    private fun checkInterrupted() {
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException("媒体读取已取消")
    }
}
