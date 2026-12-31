package com.mine.mio.core.model.text

import java.nio.charset.Charset

// 编码检测与编解码：纯 Kotlin/JVM，无 Android 依赖，可 JVM 单测直跑。
// 住 api:model 的理由同 TextEncoding：platform:container（读写文件）与 client:editor 共用，
// 但 platform:container 不能反向依赖带 Compose 的编辑器模块。
//
// 检测顺序（先到先判）：
//   ① BOM（确定性，命中即定）
//   ② 严格 UTF-8 校验（含尾部截断容忍）
//   ③ 无 BOM 的 UTF-16（看 NUL 的奇偶分布）
//   ④ GB18030 候选（高位字节占比）
//   ⑤ 兜底 Latin-1（单字节全映射，绝不丢字节）
object TextCodec {

    // 采样上限：只嗅头部，不做全文件校验（大文件不能为了检测多读一遍）
    const val SNIFF_BYTES = 8 * 1024

    private val BOM_UTF8 = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    private val BOM_UTF16LE = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
    private val BOM_UTF16BE = byteArrayOf(0xFE.toByte(), 0xFF.toByte())
    private val GB18030_CHARSET: Charset = Charset.forName("GB18030")

    // 检测编码（只读头部采样）
    //
    // ⚠ 顺序是语义，不能重排：NUL 字节在 UTF-8 里也是「合法」的，
    // 所以纯 ASCII 编码的 UTF-16 文件可以毫无阻碍地通过 UTF-8 校验。
    // 若把 isValidUtf8 放在无 BOM UTF-16 之前，UTF-16 文件会被判成 UTF-8，
    // 显示的是一串夹 NUL 的乱码，保存时再把 NUL 当正常字符写回去 = 彻底毁文件。
    fun detect(sample: ByteArray): TextEncoding {
        if (sample.startsWith(BOM_UTF8)) return TextEncoding.Utf8Bom
        if (sample.startsWith(BOM_UTF16LE)) return TextEncoding.Utf16Le
        if (sample.startsWith(BOM_UTF16BE)) return TextEncoding.Utf16Be
        if (sample.isEmpty()) return TextEncoding.Utf8
        // 无 BOM 的 UTF-16 必须先于 UTF-8 判（理由见上）
        when (looksUtf16NoBom(sample)) {
            Utf16Endian.LE -> return TextEncoding.Utf16LeNoBom
            Utf16Endian.BE -> return TextEncoding.Utf16BeNoBom
            null -> Unit
        }
        if (isValidUtf8(sample)) return TextEncoding.Utf8
        if (looksGb18030(sample)) return TextEncoding.Gb18030
        return TextEncoding.Latin1
    }

    // 按编码解码整份字节（跳过真实存在的 BOM 前缀，无 BOM 档一个字节都不跳）
    fun decode(bytes: ByteArray, encoding: TextEncoding): String {
        val skip = encoding.bomSkip.coerceAtMost(bytes.size)
        val len = bytes.size - skip
        val array = if (skip == 0) bytes else bytes.copyOfRange(skip, bytes.size)
        return when (encoding) {
            TextEncoding.Utf8, TextEncoding.Utf8Bom -> String(array, 0, len, Charsets.UTF_8)
            TextEncoding.Utf16Le, TextEncoding.Utf16LeNoBom -> String(array, 0, len, Charsets.UTF_16LE)
            TextEncoding.Utf16Be, TextEncoding.Utf16BeNoBom -> String(array, 0, len, Charsets.UTF_16BE)
            TextEncoding.Gb18030 -> String(array, 0, len, GB18030_CHARSET)
            TextEncoding.Latin1 -> String(array, 0, len, Charsets.ISO_8859_1)
        }
    }

    // 按编码编码回字节（保存时用，保证"读进来什么样、写回去什么样"）
    // ⚠ 无 BOM 档绝不补 BOM：凭空多出的 BOM 会让下次打开时被判成另一个编码档
    fun encode(text: String, encoding: TextEncoding): ByteArray = when (encoding) {
        TextEncoding.Utf8 -> text.toByteArray(Charsets.UTF_8)
        TextEncoding.Utf8Bom -> BOM_UTF8 + text.toByteArray(Charsets.UTF_8)
        TextEncoding.Utf16Le -> BOM_UTF16LE + text.toByteArray(Charsets.UTF_16LE)
        TextEncoding.Utf16Be -> BOM_UTF16BE + text.toByteArray(Charsets.UTF_16BE)
        TextEncoding.Utf16LeNoBom -> text.toByteArray(Charsets.UTF_16LE)
        TextEncoding.Utf16BeNoBom -> text.toByteArray(Charsets.UTF_16BE)
        TextEncoding.Gb18030 -> text.toByteArray(GB18030_CHARSET)
        TextEncoding.Latin1 -> text.toByteArray(Charsets.ISO_8859_1)
    }

    // 按编码流式解码：大文件不落地整份 ByteArray（10MB 文件省下 10MB 峰值内存）。
    // 跳过字节数一律取 encoding.bomSkip，与 decode 口径同源，不会两处漂移。
    fun decodeStream(stream: java.io.InputStream, encoding: TextEncoding): String {
        var left = encoding.bomSkip
        while (left > 0) {
            val n = stream.skip(left.toLong())
            if (n <= 0) break
            left -= n.toInt()
        }
        val charset = when (encoding) {
            TextEncoding.Utf8, TextEncoding.Utf8Bom -> Charsets.UTF_8
            TextEncoding.Utf16Le, TextEncoding.Utf16LeNoBom -> Charsets.UTF_16LE
            TextEncoding.Utf16Be, TextEncoding.Utf16BeNoBom -> Charsets.UTF_16BE
            TextEncoding.Gb18030 -> GB18030_CHARSET
            TextEncoding.Latin1 -> Charsets.ISO_8859_1
        }
        return java.io.InputStreamReader(stream, charset).readText()
    }

    // 编码 → Charset（窗口化读取与流式解码共用；单点收口，避免各处再抄一份 when）
    fun charsetFor(encoding: TextEncoding): Charset = when (encoding) {
        TextEncoding.Utf8, TextEncoding.Utf8Bom -> Charsets.UTF_8
        TextEncoding.Utf16Le, TextEncoding.Utf16LeNoBom -> Charsets.UTF_16LE
        TextEncoding.Utf16Be, TextEncoding.Utf16BeNoBom -> Charsets.UTF_16BE
        TextEncoding.Gb18030 -> GB18030_CHARSET
        TextEncoding.Latin1 -> Charsets.ISO_8859_1
    }

    // 严格 UTF-8 校验：容忍末尾被截断的多字节序列（采样截断很常见，不能因此误判）
    internal fun isValidUtf8(bytes: ByteArray): Boolean {
        var i = 0
        while (i < bytes.size) {
            val b = bytes[i].toInt() and 0xFF
            val need = when {
                b < 0x80 -> 0
                b in 0xC2..0xDF -> 1
                b in 0xE0..0xEF -> 2
                b in 0xF0..0xF4 -> 3
                else -> return false
            }
            if (need == 0) {
                i++
                continue
            }
            // 末尾不足：视为采样截断，不算非法
            if (i + need >= bytes.size) return true
            for (k in 1..need) {
                val c = bytes[i + k].toInt() and 0xFF
                if (c and 0xC0 != 0x80) return false
            }
            i += need + 1
        }
        return true
    }

    // 无 BOM UTF-16 的字节序判据：ASCII 内容在 UTF-16 里高字节恒为 0，NUL 只在固定一侧。
    // LE ⇒ 奇数位是 NUL（低字节在前）；BE ⇒ 偶数位是 NUL。两侧都高 = 不是 UTF-16。
    private enum class Utf16Endian { LE, BE }

    private fun looksUtf16NoBom(bytes: ByteArray): Utf16Endian? {
        if (bytes.size < 4) return null
        var evenNul = 0
        var oddNul = 0
        var i = 0
        while (i + 1 < bytes.size) {
            if (bytes[i] == 0.toByte()) evenNul++
            if (bytes[i + 1] == 0.toByte()) oddNul++
            i += 2
        }
        val pairs = bytes.size / 2
        if (pairs == 0) return null
        val evenRatio = evenNul.toDouble() / pairs
        val oddRatio = oddNul.toDouble() / pairs
        return when {
            oddRatio > 0.6 && evenRatio < 0.2 -> Utf16Endian.LE
            evenRatio > 0.6 && oddRatio < 0.2 -> Utf16Endian.BE
            else -> null
        }
    }

    // GB18030 候选：单字节里高位 0x81..0xFE 占比偏高（中文文件典型特征）
    private fun looksGb18030(bytes: ByteArray): Boolean {
        var high = 0
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            if (v in 0x81..0xFE) high++
        }
        return high.toDouble() / bytes.size > 0.15
    }

    // 读文件头部样本：只读前 SNIFF_BYTES 字节
    fun sniffBytes(stream: java.io.InputStream): ByteArray {
        val buf = ByteArray(SNIFF_BYTES)
        var read = 0
        while (read < SNIFF_BYTES) {
            val n = stream.read(buf, read, SNIFF_BYTES - read)
            if (n <= 0) break
            read += n
        }
        return if (read == 0) ByteArray(0) else buf.copyOf(read)
    }

    private fun ByteArray.startsWith(prefix: ByteArray): Boolean {
        if (size < prefix.size) return false
        for (i in prefix.indices) if (this[i] != prefix[i]) return false
        return true
    }
}
