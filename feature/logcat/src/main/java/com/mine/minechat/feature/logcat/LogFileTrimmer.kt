package com.mine.minechat.feature.logcat

import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 日志缓存文件的尾部裁剪（性能债务 #8：磁盘文件原先「全量无上限」，UI 只留 3000 行而磁盘越录越大）。
 *
 * 语义：把 [file] **原地**改写成「只剩最后 [keepLines] 行」，返回裁完后文件里的实际行数。
 *
 * 为什么不用 `readLines().takeLast(n)`：磁盘侧**保留完整行**（单行长度无上限，栈帧行可达数 KB），
 * 几千行展开成 `List<String>` 是几十 MB 级瞬时分配 —— 为了省磁盘反而制造内存尖峰。这里改为
 * **从文件末尾按块反向扫**，只读出「要保留的那一段」的字节，内存恒为一个 [BlockSize] 块。
 *
 * 为什么从换行符处切开就一定安全：反向扫到目标换行符后，**从它之后**开始抄。0x0A 不会出现在
 * UTF-8 多字节序列内部 ⇒ 切点必然落在字符边界上，不存在把汉字劈成半个的问题。
 *
 * 全套失败路径都返回 -1 且**不碰原文件**（先写临时文件、最后一步才改名覆盖）：
 * 裁剪是「毁数据」型操作，宁可这次不裁也不能把日志裁坏。
 */
internal object LogFileTrimmer {

    // 反向扫描块大小：与文件大小无关，内存恒为一块。越大扫得越快，越小越省内存。
    private const val BlockSize = 64 * 1024
    private const val Newline = '\n'.code.toByte()

    /**
     * 把 [file] 裁到只剩最后 [keepLines] 行。
     *
     * @return 裁剪后的行数；文件本来就不足 [keepLines] 行时原样返回实际行数；
     *   文件不存在 / 读写失败返回 -1（原文件保持原状，调用方按「这次没裁」处理）。
     */
    fun trimTail(file: File, keepLines: Int): Int {
        if (keepLines <= 0 || !file.isFile) return -1
        return runCatching {
            val length = file.length()
            if (length <= 0L) return@runCatching 0
            val endsWithNewline = endsWithNewline(file, length)
            val start = tailStartOffset(file, length, keepLines, endsWithNewline)
            // start == 0 表示整个文件都该留下（不足 keepLines 行），不重写、只报数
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

    /**
     * 保留段的起始字节偏移（0 = 全留）。做法：**从末尾反向数换行符**，数到第 target 个就停。
     *
     * target 差一位的原因：文件以换行结尾时，末尾那个换行符是**最后一行的终结符**，
     * 所以要多退一个换行符才是「最后 keepLines 行」的起点；不以换行结尾时末尾残段本身算一行，无需多退。
     */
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

    /** 逐块抄并数换行符：边抄边数，省一次全文件复扫。 */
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