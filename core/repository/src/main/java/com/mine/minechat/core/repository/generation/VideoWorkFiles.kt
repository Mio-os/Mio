package com.mine.minechat.core.repository.generation

import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE

internal data class VideoMetadata(val durationMs: Long, val width: Int, val height: Int)

internal class VideoWorkFiles(private val root: File, private val covers: File,
    private val inspect: (File) -> VideoMetadata = ::inspectVideo) {
    fun file(id: String) = root.resolve("works/${java.util.UUID.fromString(id)}.mp4")
    private fun staging(id: String) = root.resolve(".staging/$id.part")

    suspend fun publish(id: String, fetch: suspend (File) -> Unit): VideoMetadata {
        val target = file(id)
        if (target.isFile) return inspect(target)
        val part = staging(id)
        part.parentFile!!.mkdirs()
        target.parentFile!!.mkdirs()
        try {
            fetch(part)
            val metadata = inspect(part)
            Files.move(part.toPath(), target.toPath(), ATOMIC_MOVE)
            return metadata
        } finally { Files.deleteIfExists(part.toPath()) }
    }

    fun remove(id: String) {
        Files.deleteIfExists(file(id).toPath())
        Files.deleteIfExists(covers.resolve("$id.jpg").toPath())
        Files.deleteIfExists(staging(id).toPath())
    }
}

private fun inspectVideo(file: File): VideoMetadata {
    verifyMp4Boxes(file)
    val extractor = MediaExtractor()
    return try {
        extractor.setDataSource(file.path)
        val format = (0 until extractor.trackCount).map(extractor::getTrackFormat)
            .first { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
        VideoMetadata(format.getLong(MediaFormat.KEY_DURATION) / 1000, format.getInteger(MediaFormat.KEY_WIDTH),
            format.getInteger(MediaFormat.KEY_HEIGHT)).also { require(it.durationMs > 0 && it.width > 0 && it.height > 0) }
    } finally { extractor.release() }
}


// MediaExtractor may read "fast start" metadata even if a CDN cut off the later mdat box.
private fun verifyMp4Boxes(file: File) {
    java.io.RandomAccessFile(file, "r").use { input ->
        val end = input.length()
        var metadata = false
        var samples = false
        while (input.filePointer < end) {
            val start = input.filePointer
            val size32 = input.readInt().toLong() and 0xffffffffL
            val type = input.readInt()
            if (start == 0L) require(type == 0x66747970) { "缺少 MP4 ftyp" }
            val size = when (size32) {
                0L -> end - start
                1L -> input.readLong()
                else -> size32
            }
            val header = input.filePointer - start
            require(size >= header && size <= end - start) { "MP4 数据不完整" }
            if (type == 0x6d6f6f76 && size > header) metadata = true // moov
            if (type == 0x6d646174 && size > header) samples = true // mdat
            input.seek(start + size)
        }
        require(metadata && samples) { "MP4 缺少视频数据" }
    }
}
