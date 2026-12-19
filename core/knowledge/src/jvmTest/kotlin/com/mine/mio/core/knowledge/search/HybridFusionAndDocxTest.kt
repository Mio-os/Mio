package com.mine.mio.core.knowledge.search

import com.mine.mio.core.knowledge.chunk.DocParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

// 混合检索 RRF 融合、双语分词提取与 DOCX 纯文本抽取回归。
class HybridFusionAndDocxTest {

    @Test
    fun `extractTerms 分别抽出英文标识符与中文词段`() {
        val terms = HybridFusion.extractTerms("排查 McpClient 报 ERR_4042 和无状态协议握手问题")
        assertTrue("McpClient" in terms.ftsTokens)
        assertTrue("ERR_4042" in terms.ftsTokens)
        assertTrue(terms.cjkTerms.any { "无状态" in it || "握手" in it })
    }

    @Test
    fun `词法无命中时原样透传向量排序与分数`() {
        val vec = listOf("a" to 0.88f, "b" to 0.72f)
        assertEquals(vec, HybridFusion.fuse(vec, emptyList(), limit = 5, threshold = 0.5f))
    }

    @Test
    fun `双路命中项排到首位并能救回纯词法精确命中`() {
        val vec = listOf("only_vec" to 0.85f, "both" to 0.76f)
        val lex = listOf("both" to 4.5f, "exact_code" to 3.2f)
        val fused = HybridFusion.fuse(vec, lex, limit = 5, threshold = 0.5f)
        assertEquals("both", fused.first().first, "双路同时命中应跃居第一")
        assertTrue(fused.any { it.first == "exact_code" }, "纯词法精确命中应被 RRF 救回")
        val rescued = fused.first { it.first == "exact_code" }
        assertTrue(rescued.second >= 0.5f)
    }

    @Test
    fun `DocParser 正确解析 DOCX 段落与转义实体`() {
        val docxXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p><w:r><w:t>Hello &amp; Mio</w:t></w:r></w:p>
                <w:p><w:r><w:t>第二段：无状态 MCP</w:t></w:r></w:p>
              </w:body>
            </w:document>
        """.trimIndent()
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("word/document.xml"))
            zos.write(docxXml.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        val text = DocParser.parse(
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            baos.toByteArray(),
        )
        assertEquals("Hello & Mio\n第二段：无状态 MCP", text)
    }

    @Test
    fun `DocParser 拦截超过 16 MiB 解压体积的 DOCX 压缩炸弹且不回落为乱码`() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("word/document.xml"))
            zos.write("<w:document><w:body><w:p><w:r><w:t>".toByteArray(Charsets.UTF_8))
            val chunk = ByteArray(64 * 1024) { 'A'.code.toByte() }
            // 260 * 64 KiB = 16.25 MiB uncompressed, compresses to ~17 KB
            repeat(260) { zos.write(chunk) }
            zos.write("</w:t></w:r></w:p></w:body></w:document>".toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        val zipBomb = baos.toByteArray()
        assertTrue(zipBomb.size < 256 * 1024, "压缩炸弹本体应很小：${zipBomb.size} bytes")

        val parseEx = assertThrows(IllegalArgumentException::class.java) {
            DocParser.parse(
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                zipBomb,
            )
        }
        assertTrue(parseEx.message.orEmpty().contains("16 MiB"), parseEx.message)

        val decodeEx = assertThrows(IllegalArgumentException::class.java) {
            DocParser.decode(zipBomb)
        }
        assertTrue(decodeEx.message.orEmpty().contains("16 MiB"), decodeEx.message)
    }

    @Test
    fun `DocParser 拦截超过 2048 条目的 DOCX 压缩包`() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            repeat(DocParser.MAX_DOCX_ENTRIES + 5) { i ->
                zos.putNextEntry(ZipEntry("junk/$i.txt"))
                zos.closeEntry()
            }
            zos.putNextEntry(ZipEntry("word/document.xml"))
            zos.write("<w:p>ok</w:p>".toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        val ex = assertThrows(IllegalArgumentException::class.java) {
            DocParser.parse(
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                baos.toByteArray(),
            )
        }
        assertTrue(ex.message.orEmpty().contains("条目数"), ex.message)
    }

    @Test
    fun `DocParser 拦截前置超大非 document_xml 条目的 DOCX 压缩炸弹`() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            // >32 MiB deflated junk entry placed BEFORE a valid word/document.xml
            zos.putNextEntry(ZipEntry("word/styles.xml"))
            val chunk = ByteArray(64 * 1024) { 'S'.code.toByte() }
            repeat(520) { zos.write(chunk) } // 32.5 MiB uncompressed, ~35 KB compressed
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("word/document.xml"))
            zos.write("<w:p><w:r><w:t>tiny valid body</w:t></w:r></w:p>".toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        val zipBomb = baos.toByteArray()
        assertTrue(zipBomb.size < 256 * 1024, "前置非正文压缩炸弹本体应很小：${zipBomb.size} bytes")

        val parseEx = assertThrows(IllegalArgumentException::class.java) {
            DocParser.parse(
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                zipBomb,
            )
        }
        assertTrue(parseEx.message.orEmpty().contains("32 MiB"), parseEx.message)

        val decodeEx = assertThrows(IllegalArgumentException::class.java) {
            DocParser.decode(zipBomb)
        }
        assertTrue(decodeEx.message.orEmpty().contains("32 MiB"), decodeEx.message)
    }
}
