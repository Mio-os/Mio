package com.mine.mio.core.plugin

import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Paths
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

/**
 * 便携版 Node.js 归档解压器（纯 JVM，零外部依赖）：
 * 支持 Windows `.zip` 与 Linux `.tar.gz`，带 canonical 前缀逃逸守卫与可执行权限位恢复。
 */
internal object NodeArchiveExtractor {

    fun extractZip(
        archive: File,
        destRoot: File,
        maxEntries: Int = MAX_ENTRIES,
        maxTotalBytes: Long = MAX_TOTAL_BYTES,
    ) {
        destRoot.mkdirs()
        val rootCanon = destRoot.canonicalFile
        var entryCount = 0
        var totalBytes = 0L
        val buf = ByteArray(16 * 1024)
        ZipInputStream(archive.inputStream().buffered()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (++entryCount > maxEntries) {
                    throw PluginSandboxException("Node.js 归档条目数超过上限（$maxEntries）")
                }
                val rel = normalizeEntryPath(entry.name)
                if (rel != null) {
                    val target = safeResolve(rootCanon, rel)
                    if (entry.isDirectory) {
                        target.mkdirs()
                    } else {
                        target.parentFile?.mkdirs()
                        totalBytes = copyZipEntryBounded(zip, target, buf, totalBytes, maxTotalBytes)
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
    }

    private fun copyZipEntryBounded(
        zip: ZipInputStream,
        target: File,
        buf: ByteArray,
        currentTotal: Long,
        maxTotalBytes: Long,
    ): Long {
        var total = currentTotal
        FileOutputStream(target).use { out ->
            while (true) {
                val n = zip.read(buf)
                if (n < 0) break
                if (n.toLong() > maxTotalBytes - total) {
                    throw PluginSandboxException("Node.js 归档解压总大小超过上限（$maxTotalBytes bytes）")
                }
                total += n
                out.write(buf, 0, n)
            }
        }
        return total
    }

    fun extractTarGz(
        archive: File,
        destRoot: File,
        maxEntries: Int = MAX_ENTRIES,
        maxTotalBytes: Long = MAX_TOTAL_BYTES,
    ) {
        destRoot.mkdirs()
        val rootCanon = destRoot.canonicalFile
        archive.inputStream().buffered().use { raw ->
            GZIPInputStream(raw).use { gz ->
                val block = ByteArray(TAR_BLOCK)
                val buf = ByteArray(8192)
                var longName: String? = null
                var longLink: String? = null
                var paxPath: String? = null
                var paxLink: String? = null
                var entryCount = 0
                var totalBytes = 0L

                while (readBlock(gz, block)) {
                    if (block.all { it == 0.toByte() }) break
                    if (++entryCount > maxEntries) {
                        throw PluginSandboxException("Node.js tar 归档条目数超过上限（$maxEntries）")
                    }
                    verifyChecksum(block)
                    val magic = ascii(block, 257, 6)
                    val prefix = if (magic.startsWith("ustar")) ascii(block, 345, 155) else ""
                    val rawName = ascii(block, 0, 100).let { if (prefix.isNotEmpty()) "$prefix/$it" else it }
                    val rawLink = ascii(block, 157, 100)
                    val type = block[156].toInt().let { if (it == 0) '0' else it.toChar() }
                    val size = parseOctal(block, 124, 12)
                    if (size < 0L) throw PluginSandboxException("Node.js tar 归档条目大小非法（$size）")
                    if (size > maxTotalBytes - totalBytes) {
                        throw PluginSandboxException("Node.js tar 归档解压总大小超过上限（$maxTotalBytes bytes）")
                    }
                    val mode = parseOctal(block, 100, 8).toInt()

                    when (type) {
                        'L' -> {
                            longName = readTextPayload(gz, size).trimEnd('\u0000')
                            totalBytes += size
                            continue
                        }
                        'K' -> {
                            longLink = readTextPayload(gz, size).trimEnd('\u0000')
                            totalBytes += size
                            continue
                        }
                        'x', 'X' -> {
                            parsePax(readBytesPayload(gz, size)) { k, v ->
                                if (k == "path") paxPath = v
                                if (k == "linkpath") paxLink = v
                            }
                            totalBytes += size
                            continue
                        }
                        'g' -> {
                            skipEntryData(gz, size, buf)
                            totalBytes += size
                            continue
                        }
                    }

                    val name = paxPath ?: longName ?: rawName
                    val link = paxLink ?: longLink ?: rawLink
                    longName = null; longLink = null; paxPath = null; paxLink = null

                    val rel = normalizeEntryPath(name)
                    if (rel == null) {
                        skipEntryData(gz, size, buf)
                        totalBytes += size
                        continue
                    }
                    val target = safeResolve(rootCanon, rel)
                    when (type) {
                        '5' -> {
                            target.mkdirs()
                            applyMode(target, mode)
                            skipEntryData(gz, size, buf)
                        }
                        '0' -> {
                            target.parentFile?.mkdirs()
                            FileOutputStream(target).use { out -> copyEntryData(gz, size, buf, out) }
                            applyMode(target, mode)
                        }
                        '2' -> {
                            skipEntryData(gz, size, buf)
                            createSafeSymlink(rootCanon, target, link)
                        }
                        '1' -> {
                            skipEntryData(gz, size, buf)
                            createSafeHardlink(rootCanon, target, link)
                        }
                        else -> skipEntryData(gz, size, buf)
                    }
                    totalBytes += size
                }
            }
        }
    }

    private fun createSafeSymlink(rootCanon: File, target: File, link: String) {
        val trimmed = link.trim()
        if (trimmed.isEmpty()) return
        val parent = target.parentFile ?: rootCanon
        val resolved = if (trimmed.startsWith("/")) {
            File(rootCanon, trimmed.removePrefix("/")).canonicalFile
        } else {
            File(parent, trimmed).canonicalFile
        }
        if (!isInside(rootCanon, resolved)) {
            throw PluginSandboxException("归档 symlink 越界：$trimmed")
        }
        parent.mkdirs()
        Files.deleteIfExists(target.toPath())
        val linkText = if (trimmed.startsWith("/")) {
            parent.toPath().relativize(resolved.toPath()).toString().replace('\\', '/')
        } else {
            trimmed
        }
        runCatching { Files.createSymbolicLink(target.toPath(), Paths.get(linkText)) }
    }

    private fun createSafeHardlink(rootCanon: File, target: File, link: String) {
        val rel = normalizeEntryPath(link) ?: return
        val source = safeResolve(rootCanon, rel)
        if (!source.isFile) return
        target.parentFile?.mkdirs()
        Files.deleteIfExists(target.toPath())
        runCatching { Files.createLink(target.toPath(), source.toPath()) }
            .onFailure { source.copyTo(target, overwrite = true) }
    }

    private fun normalizeEntryPath(raw: String): String? {
        val cleaned = raw.trim().replace('\\', '/')
        if (cleaned.isEmpty()) return null
        if (cleaned.startsWith("/")) throw PluginSandboxException("归档禁止绝对路径条目：$cleaned")
        val segments = cleaned.split('/').filter { it.isNotEmpty() && it != "." }
        if (segments.any { it == ".." }) throw PluginSandboxException("归档条目路径越界：$cleaned")
        return segments.takeIf { it.isNotEmpty() }?.joinToString("/")
    }

    private fun safeResolve(rootCanon: File, rel: String): File {
        val target = File(rootCanon, rel).canonicalFile
        if (!isInside(rootCanon, target)) throw PluginSandboxException("归档条目越界：$rel")
        return target
    }

    private fun isInside(root: File, candidate: File): Boolean {
        val r = root.path
        val c = candidate.path
        return c == r || c.startsWith(if (r.endsWith(File.separator)) r else "$r${File.separator}")
    }

    private fun applyMode(target: File, mode: Int) {
        if (mode <= 0) return
        target.setReadable(mode and 0x100 != 0)
        target.setWritable(mode and 0x80 != 0)
        target.setExecutable(mode and 0x40 != 0)
    }

    private fun readBlock(input: InputStream, block: ByteArray): Boolean {
        val first = input.read()
        if (first < 0) return false
        block[0] = first.toByte()
        readFully(input, block, 1, TAR_BLOCK - 1)
        return true
    }

    private fun readFully(input: InputStream, buf: ByteArray, offset: Int, want: Int) {
        var filled = offset
        val end = offset + want
        while (filled < end) {
            val n = input.read(buf, filled, end - filled)
            if (n < 0) throw PluginSandboxException("Node.js 归档意外截断")
            filled += n
        }
    }

    private fun copyEntryData(input: InputStream, size: Long, buf: ByteArray, out: FileOutputStream) {
        var rem = size
        while (rem > 0) {
            val want = minOf(rem, buf.size.toLong()).toInt()
            readFully(input, buf, 0, want)
            out.write(buf, 0, want)
            rem -= want
        }
        skipPadding(input, size)
    }

    private fun skipEntryData(input: InputStream, size: Long, buf: ByteArray) {
        var rem = size
        while (rem > 0) {
            val want = minOf(rem, buf.size.toLong()).toInt()
            readFully(input, buf, 0, want)
            rem -= want
        }
        skipPadding(input, size)
    }

    private fun skipPadding(input: InputStream, size: Long) {
        var rem = ((TAR_BLOCK - size % TAR_BLOCK) % TAR_BLOCK).toInt()
        while (rem > 0) {
            val skipped = input.skip(rem.toLong())
            if (skipped <= 0) {
                if (input.read() < 0) return
                rem--
            } else {
                rem -= skipped.toInt()
            }
        }
    }

    private fun readBytesPayload(input: InputStream, size: Long): ByteArray {
        if (size < 0L || size > (1L shl 20)) throw PluginSandboxException("tar 扩展头大小非法（$size）")
        val bytes = ByteArray(size.toInt())
        readFully(input, bytes, 0, bytes.size)
        skipPadding(input, size)
        return bytes
    }

    private fun readTextPayload(input: InputStream, size: Long): String =
        String(readBytesPayload(input, size), Charsets.UTF_8)

    internal fun parsePax(payload: ByteArray, onPair: (String, String) -> Unit) {
        var pos = 0
        while (pos < payload.size) {
            var sp = pos
            while (sp < payload.size && payload[sp] != 0x20.toByte()) sp++
            if (sp <= pos || sp >= payload.size) return
            val len = String(payload, pos, sp - pos, Charsets.US_ASCII).toIntOrNull() ?: return
            val headerLen = sp - pos + 1
            if (len <= headerLen || pos + len > payload.size) return
            val bodyStart = sp + 1
            var bodyEnd = pos + len
            if (bodyEnd > bodyStart && payload[bodyEnd - 1] == '\n'.code.toByte()) {
                bodyEnd--
            }
            val body = String(payload, bodyStart, bodyEnd - bodyStart, Charsets.UTF_8)
            val eq = body.indexOf('=')
            if (eq > 0) onPair(body.substring(0, eq), body.substring(eq + 1))
            pos += len
        }
    }

    private fun verifyChecksum(b: ByteArray) {
        val stored = parseOctal(b, 148, 8)
        var sum = 0
        for (i in 0 until TAR_BLOCK) {
            sum += if (i in 148..155) 0x20 else (b[i].toInt() and 0xFF)
        }
        if (sum.toLong() != stored) throw PluginSandboxException("Node.js 归档校验失败")
    }

    private fun parseOctal(b: ByteArray, offset: Int, len: Int): Long {
        val text = ascii(b, offset, len).trim()
        return if (text.isEmpty()) 0L else text.toLongOrNull(8) ?: 0L
    }

    private fun ascii(b: ByteArray, offset: Int, len: Int): String =
        String(b, offset, len, Charsets.UTF_8).trimEnd('\u0000', ' ')

    private const val TAR_BLOCK = 512
    internal const val MAX_ENTRIES = 10_000
    internal const val MAX_TOTAL_BYTES = 512L * 1024L * 1024L
}
