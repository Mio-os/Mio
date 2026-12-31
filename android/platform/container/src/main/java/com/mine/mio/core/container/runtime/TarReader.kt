package com.mine.mio.core.container.runtime

import java.io.InputStream
import java.io.OutputStream

// tar 条目解析失败（头部损坏/校验不符/不支持的编码）；消息即可读中文
class TarExtractException(message: String) : RuntimeException(message)

// 一条 tar 条目头（GNU L·K 长名与 PAX path·linkpath 已并入 name/linkName）；
// type：'0' 文件 / '5' 目录 / '2' 符号链接 / '1' 硬链接 / 其余 = 设备·FIFO 等。
data class TarEntry(
    val name: String,
    val linkName: String,
    val type: Char,
    val size: Long,
    val mode: Int,
    val mtimeSeconds: Long,
)

// 低层 tar 流读取器：512B 块 + ustar prefix + GNU 'L'/'K' 长名 + PAX 扩展头 + 校验和验证；
// 安检与物化归 TarGzExtractor，本类只管「下一条是什么、数据区怎么读」。
class TarReader(private val input: InputStream) {

    private val block = ByteArray(BLOCK)
    private val scratch = ByteArray(BLOCK)
    private var pendingData = 0L
    private var pendingLongName: String? = null
    private var pendingLongLink: String? = null
    private var pendingPaxPath: String? = null
    private var pendingPaxLink: String? = null
    private var atEnd = false

    // 下一条可物化条目；null = 归档正常结束。上一条数据区未读则自动跳过
    fun nextEntry(): TarEntry? {
        if (atEnd) return null
        skipPendingData()
        while (true) {
            if (!readBlock()) { atEnd = true; return null }
            if (block.all { it == 0.toByte() }) { atEnd = true; return null }
            val raw = parseHeader(block)
            when (raw.type) {
                'L' -> { pendingLongName = readPayload(raw.size).trimEnd(NUL); continue }
                'K' -> { pendingLongLink = readPayload(raw.size).trimEnd(NUL); continue }
                'x', 'X' -> { applyPax(readPayloadBytes(raw.size)); continue }
                'g' -> { skipPendingData(raw.size); continue } // 全局 PAX：无需消费，跳过
            }
            pendingData = raw.size
            return TarEntry(
                name = pendingPaxPath ?: pendingLongName ?: raw.name,
                linkName = pendingPaxLink ?: pendingLongLink ?: raw.linkName,
                type = raw.type,
                size = raw.size,
                mode = raw.mode,
                mtimeSeconds = raw.mtime,
            ).also { clearPending() }
        }
    }

    // 把当前条目数据区拷入 out（恰好 size 字节）；随后补齐 512 对齐
    fun readData(out: OutputStream) {
        var remaining = pendingData
        while (remaining > 0) {
            val want = minOf(remaining, scratch.size.toLong()).toInt()
            readFully(scratch, 0, want)
            out.write(scratch, 0, want)
            remaining -= want
        }
        skipPadding(pendingData)
        pendingData = 0
    }

    // ---- 内部 ----

    private fun clearPending() {
        pendingLongName = null
        pendingLongLink = null
        pendingPaxPath = null
        pendingPaxLink = null
    }

    private fun skipPendingData() {
        val bytes = pendingData
        pendingData = 0
        skipPendingData(bytes)
    }

    private fun skipPendingData(bytes: Long) {
        var remaining = bytes
        while (remaining > 0) {
            val want = minOf(remaining, scratch.size.toLong()).toInt()
            readFully(scratch, 0, want)
            remaining -= want
        }
        skipPadding(bytes)
    }

    private fun skipPadding(size: Long) {
        var remaining = ((BLOCK - size % BLOCK) % BLOCK).toInt()
        while (remaining > 0) {
            val skipped = input.skip(remaining.toLong())
            if (skipped <= 0) {
                if (input.read() < 0) return
                remaining--
            } else remaining -= skipped.toInt()
        }
    }

    private fun readPayloadBytes(size: Long): ByteArray {
        if (size < 0L || size > MAX_META_PAYLOAD) {
            throw TarExtractException("tar 扩展头过大或非法（$size 字节），拒绝解析")
        }
        val bytes = ByteArray(size.toInt())
        readFully(bytes, 0, bytes.size)
        skipPadding(size)
        return bytes
    }

    private fun readPayload(size: Long): String =
        String(readPayloadBytes(size), Charsets.UTF_8)

    // 从 offset 起读满 want 字节；中途 EOF = 归档截断
    private fun readFully(buffer: ByteArray, offset: Int, want: Int) {
        var filled = offset
        val end = offset + want
        while (filled < end) {
            val read = input.read(buffer, filled, end - filled)
            if (read < 0) throw TarExtractException("tar 文件意外截断")
            filled += read
        }
    }

    // 读一个 512B 块；首字节即 EOF = 正常结束，半块 EOF = 截断报错
    private fun readBlock(): Boolean {
        val first = input.read()
        if (first < 0) return false
        block[0] = first.toByte()
        readFully(block, 1, BLOCK - 1)
        return true
    }

    private class RawHeader(
        val name: String, val linkName: String, val type: Char,
        val size: Long, val mode: Int, val mtime: Long,
    )

    private fun parseHeader(b: ByteArray): RawHeader {
        verifyChecksum(b)
        val magic = ascii(b, 257, 6)
        val prefix = if (magic.startsWith("ustar")) ascii(b, 345, 155) else ""
        val name = ascii(b, 0, 100)
        val fullName = if (prefix.isNotEmpty()) "$prefix/$name" else name
        val typeByte = b[156].toInt()
        return RawHeader(
            name = fullName,
            linkName = ascii(b, 157, 100),
            type = if (typeByte == 0) '0' else typeByte.toChar(),
            size = octal(b, 124, 12, "size"),
            mode = octal(b, 100, 8, "mode").toInt(),
            mtime = octal(b, 136, 12, "mtime"),
        )
    }

    private fun verifyChecksum(b: ByteArray) {
        val stored = octal(b, 148, 8, "checksum")
        var sum = 0
        for (i in 0 until BLOCK) {
            sum += if (i in CHKSUM_RANGE) SPACE else (b[i].toInt() and 0xFF)
        }
        if (sum.toLong() != stored) throw TarExtractException("tar 头部校验和不符（归档损坏）")
    }

    private fun octal(b: ByteArray, offset: Int, length: Int, field: String): Long {
        if ((b[offset].toInt() and 0x80) != 0) {
            throw TarExtractException("不支持的 tar base-256 数值编码（$field）")
        }
        val text = ascii(b, offset, length).trim()
        if (text.isEmpty()) return 0L
        return text.toLongOrNull(8) ?: throw TarExtractException("tar 头部 $field 字段非法: $text")
    }

    private fun ascii(b: ByteArray, offset: Int, length: Int) =
        String(b, offset, length, Charsets.UTF_8).trimEnd(NUL, ' ')

    // PAX 记录流：`<byte_len> <key>=<value>\n` 按 UTF-8 字节长度串接；只消费 path / linkpath 两键
    private fun applyPax(payload: ByteArray) {
        var pos = 0
        while (pos < payload.size) {
            var space = pos
            while (space < payload.size && payload[space] != SPACE.toByte()) space++
            if (space <= pos || space >= payload.size) return
            val len = String(payload, pos, space - pos, Charsets.US_ASCII).toIntOrNull() ?: return
            val headerLen = space - pos + 1
            if (len <= headerLen || pos + len > payload.size) return
            val bodyStart = space + 1
            var bodyEnd = pos + len
            if (bodyEnd > bodyStart && payload[bodyEnd - 1] == '\n'.code.toByte()) {
                bodyEnd--
            }
            val body = String(payload, bodyStart, bodyEnd - bodyStart, Charsets.UTF_8)
            val eq = body.indexOf('=')
            if (eq > 0) {
                val value = body.substring(eq + 1)
                when (body.substring(0, eq)) {
                    "path" -> pendingPaxPath = value
                    "linkpath" -> pendingPaxLink = value
                }
            }
            pos += len
        }
    }

    private companion object {
        const val BLOCK = 512
        const val SPACE = 0x20
        const val MAX_META_PAYLOAD = 1L shl 20 // 扩展头 1MB 上限，防畸形归档撑爆内存
        val CHKSUM_RANGE = 148..155
        val NUL = 0.toChar()
    }
}
