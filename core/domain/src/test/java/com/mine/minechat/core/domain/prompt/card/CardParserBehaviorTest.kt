package com.mine.minechat.core.domain.prompt.card

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Deflater

/**
 * 阶段 G 行为测试：锁定 [CharacterCardJsonParser] 容器层边界（golden 之外的错误路径
 * 与文档化偏差，忠实点对照 loader.py）：
 *  1. PNG 签名校验 / chunk 截断 / 无文本块 / 无 ccv3-chara 关键字 → IllegalArgumentException；
 *  2. ccv3 内容为顶层非对象（JSON 数组）→ 候选作废，回落 chara（_try_decode 的 dict 检查）；
 *  3. 关键字大小写不敏感（loader `k.lower() == kw`）；
 *  4. `data` 存在但为 null → 照常归一（loader.py 会带病透传至下游崩溃，Kotlin 更健壮，
 *     文档化偏差，见 normalizeV2 KDoc）；
 *  5. JSON 文件顶层非对象 → IllegalArgumentException。
 */
class CardParserBehaviorTest {

    // ── PNG 合成助手（与 gen_card_golden.py 同构） ──

    private val pngSig = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    private fun be32(v: Int) = byteArrayOf(
        (v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())

    private fun chunk(type: String, data: ByteArray): ByteArray {
        val t = type.toByteArray(Charsets.US_ASCII)
        val crc = java.util.zip.CRC32()
        crc.update(t)
        crc.update(data)
        return be32(data.size) + t + data + be32(crc.value.toInt())
    }

    private fun png(vararg chunks: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(pngSig)
        chunks.forEach { out.write(it) }
        out.write(chunk("IEND", ByteArray(0)))
        return out.toByteArray()
    }

    private fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))

    private fun textChunk(kw: String, payload: String) = chunk(
        "tEXt",
        kw.toByteArray(Charsets.ISO_8859_1) + byteArrayOf(0) + payload.toByteArray(Charsets.ISO_8859_1))

    private fun ztxtChunk(kw: String, payload: String): ByteArray {
        val d = Deflater()
        val raw = payload.toByteArray(Charsets.UTF_8)
        d.setInput(raw)
        d.finish()
        val buf = ByteArrayOutputStream()
        val tmp = ByteArray(4096)
        while (!d.finished()) buf.write(tmp, 0, d.deflate(tmp))
        d.end()
        return chunk("zTXt", kw.toByteArray(Charsets.ISO_8859_1) + byteArrayOf(0, 0) + buf.toByteArray())
    }

    private val cardJson = """{"spec":"chara_card_v3","spec_version":"3.0",""" +
        """"name":"行为卡","data":{"name":"行为卡","description":"描述","first_mes":"开场"}}"""

    // ── 错误路径 ──

    @Test
    fun `bad png signature throws`() {
        val ex = assertThrows(IllegalArgumentException::class.java) {
            CharacterCardJsonParser.parse("x.png", "根本不是PNG".toByteArray())
        }
        assertTrue(ex.message!!.contains("签名"))
    }

    @Test
    fun `truncated chunk throws`() {
        val truncated = pngSig + be32(100) + "tEXt".toByteArray() + ByteArray(5)
        val ex = assertThrows(IllegalArgumentException::class.java) {
            CharacterCardJsonParser.parse("x.png", truncated)
        }
        assertTrue(ex.message!!.contains("不完整"))
    }

    @Test
    fun `png without text chunks throws`() {
        val ex = assertThrows(IllegalArgumentException::class.java) {
            CharacterCardJsonParser.parse("x.png", png())
        }
        assertTrue(ex.message!!.contains("没有任何"))
    }

    @Test
    fun `png without card keywords throws`() {
        val bytes = png(textChunk("other", b64(cardJson)))
        val ex = assertThrows(IllegalArgumentException::class.java) {
            CharacterCardJsonParser.parse("x.png", bytes)
        }
        assertTrue(ex.message!!.contains("无可用"))
    }

    @Test
    fun `json file top-level array throws`() {
        assertThrows(IllegalArgumentException::class.java) {
            CharacterCardJsonParser.parse("x.json", "[1,2]".toByteArray())
        }
    }

    // ── 宽容解码 / 回落 ──

    @Test
    fun `ccv3 non-object falls back to chara`() {
        val bytes = png(
            textChunk("ccv3", b64("[1,2]")),          // 顶层数组 → 候选作废
            textChunk("chara", b64(cardJson)))
        val parsed = CharacterCardJsonParser.parse("x.png", bytes)
        assertEquals("行为卡", parsed.fields.name)
        assertEquals("描述", parsed.fields.description)
    }

    @Test
    fun `keyword match is case insensitive`() {
        val bytes = png(textChunk("CCV3", b64(cardJson)))
        assertEquals("行为卡", CharacterCardJsonParser.parse("x.png", bytes).fields.name)
    }

    @Test
    fun `ztxt chunk is inflated`() {
        val bytes = png(ztxtChunk("chara", cardJson))
        assertEquals("行为卡", CharacterCardJsonParser.parse("x.png", bytes).fields.name)
    }

    // ── 文档化偏差：data=null 照常归一 ──

    @Test
    fun `data null is normalized from root`() {
        val text = """{"name":"空data卡","description":"d","first_mes":"f","data":null}"""
        val parsed = CharacterCardJsonParser.parse("x.json", text.toByteArray())
        assertEquals("空data卡", parsed.fields.name)
        assertEquals("d", parsed.fields.description)
        assertEquals("f", parsed.fields.firstMessage)
        assertNull(parsed.book)
        assertTrue(parsed.regexScripts.isEmpty())
    }
}
