package com.mine.minechat.feature.logcat

import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption

// 日志缓存文件的尾部裁剪：把 [file] 原地改写成只剩最后 [keepLines] 行，返回裁后的实际行数
// 从文件末尾按块反向扫，内存恒为一个块；失败返回 -1 且不碰原文件
internal object LogFileTrimmer {

    // 反向扫描块大小：内存恒为一块
    private const val BlockSize = 64 * 1024
    private const val Newline = '\n'.code.toByte()

    // 把 [file] 裁到只剩最后 [keepLines] 行；失败返回 -1（原文件保持原状）
    fun trimTail(file: File, keepLines: Int): Int {
        if (keepLines <= 0 || !file.isFile) return -1
        return runCatching {
            val tmp = File(file.parentFile, "${file.name}.trim")
            try {
                RandomAccessFile(file, "r").use { input ->
                    val length = input.length()
                    if (length == 0L) return@runCatching 0
                    val buffer = ByteArray(minOf(length, BlockSize.toLong()).toInt())
                    val tail = locateTail(input, length, keepLines, buffer)
                    if (tail.start == 0L) return@runCatching tail.lines
                    input.seek(tail.start)
                    tmp.outputStream().use { output ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                        }
                    }
                }
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                keepLines
            } catch (error: Exception) {
                tmp.delete()
                throw error
            }
        }.getOrDefault(-1)
    }

    private data class Tail(val start: Long, val lines: Int)

    private fun locateTail(input: RandomAccessFile, length: Long, keepLines: Int, buffer: ByteArray): Tail {
        var position = length
        var lines = 0
        while (position > 0) {
            val size = minOf(buffer.size.toLong(), position).toInt()
            position -= size
            input.seek(position)
            input.readFully(buffer, 0, size)
            if (position + size == length && buffer[size - 1] != Newline) lines++
            for (i in size - 1 downTo 0) {
                if (buffer[i] == Newline) {
                    if (lines == keepLines) return Tail(position + i + 1, lines)
                    lines++
                }
            }
        }
        return Tail(0, lines)
    }
}