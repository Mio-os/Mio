package com.mine.minechat.core.network.voice

import java.nio.ByteBuffer
import java.nio.ByteOrder

// 仅在 HTTP 完整收尾后调用。流式 WAV 可使用未知长度哨兵，交播放器前补成实际长度。
internal fun checkTtsWav(bytes: ByteArray, label: String, streamed: Boolean = false): ByteArray {
    val invalid = "$label 返回的 WAV 无效或不完整"
    check(bytes.size >= 12 && bytes.chunkId(0, "RIFF") && bytes.chunkId(8, "WAVE")) { invalid }
    val wave = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    val riffSize = wave.u32(4)
    val patchRiff = streamed && riffSize.isStreamingSize()
    check(patchRiff || riffSize == bytes.size - 8L) { invalid }

    var p = 12
    var frameSize = 0
    var hasAudio = false
    while (p + 8L <= bytes.size) {
        val declaredSize = wave.u32(p + 4)
        val start = p + 8
        val isData = bytes.chunkId(p, "data")
        val patchData = isData && streamed && declaredSize.isStreamingSize()
        val size = if (patchData) bytes.size - start.toLong() else declaredSize
        check(size <= bytes.size - start.toLong()) { invalid }
        when {
            bytes.chunkId(p, "fmt ") -> {
                check(size >= 16) { invalid }
                frameSize = wave.getShort(start + 12).toInt() and 0xFFFF
            }
            isData -> {
                check(frameSize > 0 && size > 0 && size % frameSize == 0L) { invalid }
                if (patchData) wave.putInt(p + 4, size.toInt())
                hasAudio = true
            }
        }
        val end = start + size + (size and 1L)
        check(end <= bytes.size) { invalid }
        p = end.toInt()
    }
    check(hasAudio && p == bytes.size) { invalid }
    if (patchRiff) wave.putInt(4, bytes.size - 8)
    return bytes
}

private fun Long.isStreamingSize(): Boolean = this == 0L || this == 0xFFFFFFFFL || this == 0x7FFFFFFFL

private fun ByteBuffer.u32(offset: Int): Long = getInt(offset).toLong() and 0xFFFFFFFFL

private fun ByteArray.chunkId(offset: Int, id: String): Boolean =
    id.indices.all { this[offset + it].toInt() == id[it].code }
