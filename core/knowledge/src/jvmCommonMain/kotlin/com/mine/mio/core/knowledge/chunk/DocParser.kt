package com.mine.mio.core.knowledge.chunk

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipInputStream

// 文档文本抽取：支持 UTF-8 纯文本/Markdown/代码（去 BOM）与纯 JDK 解析 DOCX（word/document.xml）。
// 内容为空/全空白抛可读异常，不静默产零块文档。
object DocParser {

    private const val UTF8_BOM = '\uFEFF'
    private const val DOCX_MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    internal const val MAX_DOCX_ENTRIES = 2_048
    internal const val MAX_DOCX_XML_BYTES = 16 * 1024 * 1024
    internal const val MAX_DOCX_TOTAL_BYTES = 32 * 1024 * 1024
    private val xmlTagRegex = Regex("""<[^>]+>""")
    private val interTagWhitespaceRegex = Regex(""">\s+<""")
    private val docxParagraphRegex = Regex("""</w:p>""")
    private val docxBreakRegex = Regex("""<w:br\b[^>]*/>""")
    private val docxTabRegex = Regex("""<w:tab\b[^>]*/>""")

    fun decode(bytes: ByteArray): String {
        if (isZip(bytes)) {
            extractDocxText(bytes)?.let { return it }
        }
        return bytes.toString(Charsets.UTF_8).removePrefix(UTF8_BOM.toString())
    }

    // 抽取纯文本；空白内容抛可读异常。
    fun parse(mime: String, bytes: ByteArray): String {
        val text = if (mime.equals(DOCX_MIME, ignoreCase = true) || isZip(bytes)) {
            extractDocxText(bytes) ?: bytes.toString(Charsets.UTF_8).removePrefix(UTF8_BOM.toString())
        } else {
            bytes.toString(Charsets.UTF_8).removePrefix(UTF8_BOM.toString())
        }
        if (text.isBlank()) error("文件内容为空或无法解析为文本")
        return text
    }

    private fun isZip(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() &&
            bytes[2] == 0x03.toByte() && bytes[3] == 0x04.toByte()

    private fun extractDocxText(bytes: ByteArray): String? {
        return try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                var entries = 0
                var totalInflatedBytes = 0L
                val buf = ByteArray(8 * 1024)
                var entry = zis.nextEntry
                while (entry != null) {
                    entries++
                    if (entries > MAX_DOCX_ENTRIES) {
                        throw IllegalArgumentException("DOCX 条目数超过上限（$MAX_DOCX_ENTRIES），疑似压缩炸弹")
                    }
                    val remainingTotal = MAX_DOCX_TOTAL_BYTES.toLong() - totalInflatedBytes
                    if (entry.size > remainingTotal) {
                        throw IllegalArgumentException("DOCX 解压总体积超过上限（${MAX_DOCX_TOTAL_BYTES / (1024 * 1024)} MiB），疑似压缩炸弹")
                    }
                    if (entry.name == "word/document.xml") {
                        val xmlLimit = minOf(MAX_DOCX_XML_BYTES.toLong(), remainingTotal).toInt()
                        val xmlBytes = readEntryBounded(zis, entry.size, xmlLimit, buf)
                        return stripDocxXml(xmlBytes.toString(Charsets.UTF_8))
                    }
                    totalInflatedBytes = drainEntryBounded(zis, totalInflatedBytes, MAX_DOCX_TOTAL_BYTES.toLong(), buf)
                    entry = zis.nextEntry
                }
            }
            null
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (_: IOException) {
            // 非合法 ZIP 文件回退按纯文本解析
            null
        }
    }

    private fun readEntryBounded(zis: ZipInputStream, declaredSize: Long, maxBytes: Int, buf: ByteArray): ByteArray {
        if (declaredSize > maxBytes.toLong()) {
            throw IllegalArgumentException("DOCX 正文 XML 声明大小超过 ${maxBytes / (1024 * 1024)} MiB 上限，疑似压缩炸弹")
        }
        val out = ByteArrayOutputStream()
        var total = 0
        while (true) {
            val want = minOf(buf.size, maxBytes + 1 - total)
            val n = zis.read(buf, 0, want)
            if (n < 0) break
            total += n
            if (total > maxBytes) {
                throw IllegalArgumentException("DOCX 正文 XML 解压后超过 ${maxBytes / (1024 * 1024)} MiB 上限，疑似压缩炸弹")
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun drainEntryBounded(zis: ZipInputStream, currentTotal: Long, maxTotalBytes: Long, buf: ByteArray): Long {
        var total = currentTotal
        while (true) {
            val n = zis.read(buf)
            if (n < 0) return total
            total += n
            if (total > maxTotalBytes) {
                throw IllegalArgumentException("DOCX 解压总体积超过上限（${maxTotalBytes / (1024 * 1024)} MiB），疑似压缩炸弹")
            }
        }
    }

    private fun stripDocxXml(xml: String): String {
        val compact = interTagWhitespaceRegex.replace(xml, "><")
        val withBreaks = compact
            .replace(docxParagraphRegex, "\n")
            .replace(docxBreakRegex, "\n")
            .replace(docxTabRegex, "\t")
        return unescapeXml(xmlTagRegex.replace(withBreaks, ""))
            .lines()
            .joinToString("\n") { it.trimEnd() }
            .trim()
    }

    private fun unescapeXml(raw: String): String = raw
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
}
