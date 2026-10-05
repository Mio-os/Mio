package com.mine.minechat.core.workenv.linuxenv

import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

/**
 * 测试用：手工构造 tar 夹具（POSIX ustar / GNU 头 + 数据区 + 收尾双零块 + gzip）——
 * TarGzExtractorTest / RootfsInstallerTest 造输入包用，不依赖任何系统 tar 工具。
 * 头部字段偏移与校验和算法照 POSIX 规范手写，与 TarReader 互为对拍。
 */
object TarTestUtil {

    private val NUL = 0.toChar()
    private val POSIX_MAGIC = "ustar$NUL"
    private val GNU_MAGIC = "ustar  $NUL"

    /** 各条目块序列拼接 + gzip；自动补收尾双零块。 */
    fun buildTarGz(vararg entries: List<ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { gz ->
            entries.flatMap { it }.forEach { gz.write(it) }
            gz.write(ByteArray(1024))
        }
        return out.toByteArray()
    }

    fun dir(name: String, mode: Int = 493): List<ByteArray> {
        val n = if (name.endsWith("/")) name else "$name/"
        return listOf(header(n, 0L, '5', mode = mode))
    }

    fun file(name: String, content: String, mode: Int = 420, mtime: Long = 0L): List<ByteArray> =
        file(name, content.toByteArray(Charsets.UTF_8), mode, mtime)

    fun file(name: String, content: ByteArray, mode: Int = 420, mtime: Long = 0L): List<ByteArray> =
        listOf(header(name, content.size.toLong(), '0', mode = mode, mtime = mtime), dataBlocks(content))

    fun symlink(name: String, target: String): List<ByteArray> =
        listOf(header(name, 0L, '2', linkName = target))

    fun hardlink(name: String, target: String): List<ByteArray> =
        listOf(header(name, 0L, '1', linkName = target))

    /** GNU 长名：'L' 扩展头（数据区 = 全名+NUL）+ 截断名主头 + 数据。 */
    fun gnuLongFile(longName: String, content: String): List<ByteArray> {
        val payload = longName.toByteArray(Charsets.UTF_8) + 0.toByte()
        val bytes = content.toByteArray(Charsets.UTF_8)
        return listOf(
            header("././@LongLink", payload.size.toLong(), 'L', magic = GNU_MAGIC),
            dataBlocks(payload),
            header(longName.take(99), bytes.size.toLong(), '0'),
            dataBlocks(bytes),
        )
    }

    /** PAX 长路径：'x' 扩展头（path 记录）+ 短名主头 + 数据。 */
    fun paxFile(longPath: String, content: String): List<ByteArray> {
        val record = paxRecord("path", longPath).toByteArray(Charsets.UTF_8)
        val bytes = content.toByteArray(Charsets.UTF_8)
        return listOf(
            header("PaxHeaders.0/f", record.size.toLong(), 'x'),
            dataBlocks(record),
            header(longPath.takeLast(99), bytes.size.toLong(), '0'),
            dataBlocks(bytes),
        )
    }

    /** PAX 记录 `<len> key=value\n`（len 含自身十进制位数，迭代到不动点）。 */
    fun paxRecord(key: String, value: String): String {
        var len = key.length + value.length + 3
        while (true) {
            val candidate = "$len $key=$value\n"
            if (candidate.length == len) return candidate
            len = candidate.length
        }
    }

    fun header(
        name: String,
        size: Long,
        type: Char,
        linkName: String = "",
        mode: Int = 420,
        mtime: Long = 0L,
        magic: String = POSIX_MAGIC,
    ): ByteArray {
        val b = ByteArray(512)
        putField(b, 0, name, 100)
        putOctal(b, 100, 8, mode.toLong())
        putOctal(b, 108, 8, 0L) // uid
        putOctal(b, 116, 8, 0L) // gid
        putOctal(b, 124, 12, size)
        putOctal(b, 136, 12, mtime)
        b[156] = type.code.toByte()
        putField(b, 157, linkName, 100)
        putField(b, 257, magic, 8)
        if (magic == POSIX_MAGIC) putField(b, 263, "00", 2)
        for (i in 148..155) b[i] = ' '.code.toByte()
        val sum = b.fold(0) { acc, byte -> acc + (byte.toInt() and 0xFF) }
        val checksum = "%06o".format(sum)
        for (i in 0 until 6) b[148 + i] = checksum[i].code.toByte()
        b[154] = 0
        b[155] = ' '.code.toByte()
        return b
    }

    private fun putField(b: ByteArray, offset: Int, value: String, length: Int) {
        val src = value.toByteArray(Charsets.UTF_8)
        System.arraycopy(src, 0, b, offset, minOf(src.size, length))
    }

    private fun putOctal(b: ByteArray, offset: Int, length: Int, value: Long) {
        putField(b, offset, "%0${length - 1}o".format(value), length)
    }

    private fun dataBlocks(content: ByteArray): ByteArray {
        if (content.isEmpty()) return ByteArray(0)
        return content.copyOf(((content.size + 511) / 512) * 512)
    }
}
