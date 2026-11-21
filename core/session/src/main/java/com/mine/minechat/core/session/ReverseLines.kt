package com.mine.minechat.core.session

import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.nio.ByteBuffer

/** endExclusive 可取活动段长度或旧页首行偏移。仅交付换行已提交的 UTF-8 行。 */
internal fun readLinesBackwards(input: FileInputStream, endExclusive: Long, accept: (Long, ByteArray) -> Boolean) {
    val channel = input.channel
    val buffer = ByteArray(8192)
    val reversed = ByteArrayOutputStream()
    var position = endExclusive
    var hasEnd = false
    fun deliver(offset: Long): Boolean {
        if (reversed.size() == 0) return true
        val line = reversed.toByteArray().also { it.reverse() }
        reversed.reset()
        return accept(offset, line)
    }
    while (position > 0) {
        val count = minOf(position, buffer.size.toLong()).toInt()
        position -= count
        channel.position(position)
        val window = ByteBuffer.wrap(buffer, 0, count)
        while (window.hasRemaining()) if (channel.read(window) < 0) return
        for (i in count - 1 downTo 0) {
            if (buffer[i] == 10.toByte()) {
                if (hasEnd && !deliver(position + i + 1)) return
                hasEnd = true
            } else if (hasEnd) reversed.write(buffer[i].toInt())
        }
    }
    if (hasEnd) deliver(0)
}
