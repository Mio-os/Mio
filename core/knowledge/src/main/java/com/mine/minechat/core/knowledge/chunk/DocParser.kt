package com.mine.minechat.core.knowledge.chunk

import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

// 文档文本抽取：支持 UTF-8 纯文本/Markdown/代码（去 BOM）与纯 JDK 解析 DOCX（word/document.xml）。
// 内容为空/全空白抛可读异常，不静默产零块文档。
object DocParser {

    private const val UTF8_BOM = '\uFEFF'
    private const val DOCX_MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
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

    private fun extractDocxText(bytes: ByteArray): String? = runCatching {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (entry.name == "word/document.xml") {
                    val xml = zis.readBytes().toString(Charsets.UTF_8)
                    return@runCatching stripDocxXml(xml)
                }
                entry = zis.nextEntry
            }
        }
        null
    }.getOrNull()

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
