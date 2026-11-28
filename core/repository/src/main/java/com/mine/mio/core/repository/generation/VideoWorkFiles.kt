package com.mine.mio.core.repository.generation

import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

data class VideoMetadata(val durationMs: Long, val width: Int, val height: Int)

// 视频文件元数据校验端口：JVM 默认走纯 Kotlin MP4 盒解析；Android 可由 core:repository-android 注入 MediaExtractor 校验。
fun interface VideoFileInspector {
    fun inspect(file: File): VideoMetadata
}

val DefaultVideoFileInspector = VideoFileInspector(::inspectMp4Metadata)

internal class VideoWorkFiles(
    private val root: File,
    private val covers: File,
    private val inspect: (File) -> VideoMetadata = DefaultVideoFileInspector::inspect,
) {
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
            try {
                Files.move(part.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (_: Exception) {
                Files.move(part.toPath(), target.toPath(), REPLACE_EXISTING)
            }
            return metadata
        } finally {
            Files.deleteIfExists(part.toPath())
        }
    }

    fun remove(id: String) {
        Files.deleteIfExists(file(id).toPath())
        Files.deleteIfExists(covers.resolve("$id.jpg").toPath())
        Files.deleteIfExists(staging(id).toPath())
    }
}

// 校验顶层 MP4 盒完整性（防止 CDN 截断尾部 mdat 盒）。
fun verifyMp4Boxes(file: File) {
    RandomAccessFile(file, "r").use { input ->
        val end = input.length()
        var metadata = false
        var samples = false
        while (input.filePointer < end) {
            val start = input.filePointer
            require(end - start >= 8) { "MP4 数据不完整" }
            val size32 = input.readInt().toLong() and 0xffffffffL
            val type = input.readInt()
            if (start == 0L) require(type == BOX_FTYP) { "缺少 MP4 ftyp" }
            val size = when (size32) {
                0L -> end - start
                1L -> {
                    require(end - start >= 16) { "MP4 数据不完整" }
                    input.readLong()
                }
                else -> size32
            }
            val header = input.filePointer - start
            require(size >= header && size <= end - start) { "MP4 数据不完整" }
            if (type == BOX_MOOV && size > header) metadata = true
            if (type == BOX_MDAT && size > header) samples = true
            input.seek(start + size)
        }
        require(metadata && samples) { "MP4 缺少视频数据" }
    }
}

// 纯 Kotlin MP4 盒解析器：校验顶层盒并从 moov/mvhd + trak(vide)/tkhd 提取时长与分辨率。
fun inspectMp4Metadata(file: File): VideoMetadata {
    verifyMp4Boxes(file)
    RandomAccessFile(file, "r").use { input ->
        val end = input.length()
        while (input.filePointer + 8 <= end) {
            val (payloadStart, boxEnd, type) = readBox(input, end) ?: break
            if (type == BOX_MOOV) {
                return parseMoov(input, payloadStart, boxEnd)
            }
            input.seek(boxEnd)
        }
    }
    throw IllegalArgumentException("MP4 缺少 moov 元数据")
}

private fun parseMoov(input: RandomAccessFile, start: Long, end: Long): VideoMetadata {
    var movieDurationMs = 0L
    var videoWidth = 0
    var videoHeight = 0
    var videoDurationMs = 0L
    input.seek(start)
    while (input.filePointer + 8 <= end) {
        val (pStart, boxEnd, type) = readBox(input, end) ?: break
        when (type) {
            BOX_MVHD -> movieDurationMs = parseMvhdDurationMs(input, pStart, boxEnd)
            BOX_TRAK -> {
                val track = parseTrak(input, pStart, boxEnd)
                if (track != null) {
                    videoWidth = track.width
                    videoHeight = track.height
                    if (track.durationMs > 0) videoDurationMs = track.durationMs
                }
            }
        }
        input.seek(boxEnd)
    }
    val duration = if (videoDurationMs > 0L) videoDurationMs else movieDurationMs
    return VideoMetadata(duration, videoWidth, videoHeight).also {
        require(it.durationMs > 0 && it.width > 0 && it.height > 0) { "MP4 缺少可读视频轨道" }
    }
}

private fun parseMvhdDurationMs(input: RandomAccessFile, start: Long, end: Long): Long {
    if (end - start < 20) return 0L
    input.seek(start)
    val version = input.readUnsignedByte()
    input.skipBytes(3) // flags
    val timescale: Long
    val duration: Long
    if (version == 1) {
        if (end - start < 32) return 0L
        input.skipBytes(16) // creation + modification
        timescale = input.readInt().toLong() and 0xffffffffL
        duration = input.readLong()
    } else {
        input.skipBytes(8) // creation + modification
        timescale = input.readInt().toLong() and 0xffffffffL
        duration = input.readInt().toLong() and 0xffffffffL
    }
    return if (timescale > 0 && duration > 0) (duration * 1000L) / timescale else 0L
}

private fun parseTrak(input: RandomAccessFile, start: Long, end: Long): VideoMetadata? {
    var width = 0
    var height = 0
    var isVideo = false
    var mdhdDurationMs = 0L
    input.seek(start)
    while (input.filePointer + 8 <= end) {
        val (pStart, boxEnd, type) = readBox(input, end) ?: break
        when (type) {
            BOX_TKHD -> {
                val dims = parseTkhdSize(input, pStart, boxEnd)
                width = dims.first
                height = dims.second
            }
            BOX_MDIA -> {
                val (vide, dur) = parseMdia(input, pStart, boxEnd)
                if (vide) isVideo = true
                if (dur > 0) mdhdDurationMs = dur
            }
        }
        input.seek(boxEnd)
    }
    return if (isVideo && width > 0 && height > 0) VideoMetadata(mdhdDurationMs, width, height) else null
}

private fun parseTkhdSize(input: RandomAccessFile, start: Long, end: Long): Pair<Int, Int> {
    if (end - start < 84) return 0 to 0
    input.seek(start)
    val version = input.readUnsignedByte()
    val sizeOffset = if (version == 1) 88 else 76
    if (end - start < sizeOffset + 8) return 0 to 0
    input.seek(start + sizeOffset)
    val w = (input.readInt() ushr 16) and 0xFFFF
    val h = (input.readInt() ushr 16) and 0xFFFF
    return w to h
}

private fun parseMdia(input: RandomAccessFile, start: Long, end: Long): Pair<Boolean, Long> {
    var isVideo = false
    var durationMs = 0L
    input.seek(start)
    while (input.filePointer + 8 <= end) {
        val (pStart, boxEnd, type) = readBox(input, end) ?: break
        when (type) {
            BOX_MDHD -> durationMs = parseMvhdDurationMs(input, pStart, boxEnd)
            BOX_HDLR -> {
                if (boxEnd - pStart >= 12) {
                    input.seek(pStart + 8)
                    if (input.readInt() == HANDLER_VIDE) isVideo = true
                }
            }
        }
        input.seek(boxEnd)
    }
    return isVideo to durationMs
}

private fun readBox(input: RandomAccessFile, limit: Long): Triple<Long, Long, Int>? {
    val start = input.filePointer
    if (limit - start < 8) return null
    val size32 = input.readInt().toLong() and 0xffffffffL
    val type = input.readInt()
    val size = when (size32) {
        0L -> limit - start
        1L -> if (limit - start >= 16) input.readLong() else return null
        else -> size32
    }
    val payloadStart = input.filePointer
    val boxEnd = start + size
    if (boxEnd < payloadStart || boxEnd > limit) return null
    return Triple(payloadStart, boxEnd, type)
}

private const val BOX_FTYP = 0x66747970
private const val BOX_MOOV = 0x6d6f6f76
private const val BOX_MDAT = 0x6d646174
private const val BOX_MVHD = 0x6d766864
private const val BOX_TRAK = 0x7472616b
private const val BOX_TKHD = 0x746b6864
private const val BOX_MDIA = 0x6d646961
private const val BOX_MDHD = 0x6d646864
private const val BOX_HDLR = 0x68646c72
private const val HANDLER_VIDE = 0x76696465
