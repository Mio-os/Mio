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
            val length = file.length()
            if (length <= 0L) return@runCatching 0
            val endsWithNewline = endsWithNewline(file, length)
            val start = tailStartOffset(file, length, keepLines, endsWithNewline)
            // start == 0 表示整个文件都该留下，不重写、只报数
            if (start <= 0L) return@runCatching countNewlines(file) + if (endsWithNewline) 0 else 1

            val tmp = File(file.parentFile, "${file.name}.trim")
            val kept = runCatching {
                RandomAccessFile(file, "r").use { input ->
                    input.seek(start)
                    tmp.outputStream().use { output -> copyAndCount(input, output) }
                } + if (endsWithNewline) 0 else 1
            }.getOrElse { e ->
                tmp.delete()
                throw e
            }
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            kept
        }.getOrDefault(-1)
    }

    // 保留段的起始字节偏移（0 = 全留）：从末尾反向数换行符，数到第 target 个就停
    private fun tailStartOffset(file: File, length: Long, keepLines: Int, endsWithNewline: Boolean): Long {
        val target = keepLines + if (endsWithNewline) 1 else 0
        RandomAccessFile(file, "r").use { raf ->
            val buf = ByteArray(BlockSize)
            var pos = length
            var seen = 0
            while (pos > 0L) {
                val readLen = minOf(BlockSize.toLong(), pos).toInt()
                pos -= readLen
                raf.seek(pos)
                raf.readFully(buf, 0, readLen)
                for (i in readLen - 1 downTo 0) {
                    if (buf[i] == Newline) {
                        seen++
                        if (seen == target) return pos + i + 1
                    }
                }
            }
        }
        // 换行符不够 ⇒ 整个文件都不足 keepLines 行
        return 0L
    }

    private fun endsWithNewline(file: File, length: Long): Boolean =
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(length - 1)
            raf.read() == Newline.toInt()
        }

    // 逐块抄并数换行符：边抄边数，省一次复扫
    private fun copyAndCount(input: RandomAccessFile, output: java.io.OutputStream): Int {
        val buf = ByteArray(BlockSize)
        var newlines = 0
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            output.write(buf, 0, n)
            for (i in 0 until n) if (buf[i] == Newline) newlines++
        }
        return newlines
    }

    private fun countNewlines(file: File): Int {
        RandomAccessFile(file, "r").use { raf ->
            val buf = ByteArray(BlockSize)
            var newlines = 0
            while (true) {
                val n = raf.read(buf)
                if (n <= 0) break
                for (i in 0 until n) if (buf[i] == Newline) newlines++
            }
            return newlines
        }
    }
}