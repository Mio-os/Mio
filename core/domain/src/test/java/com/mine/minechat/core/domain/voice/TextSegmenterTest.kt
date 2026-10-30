package com.mine.minechat.core.domain.voice

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 长文分段器单测（[TextSegmenter.split]）。
 *
 * 这是 TTS 链路上**唯一一处纯算法**，且它的失败模式全是静默的：
 * 切超限 = 服务端 400（有报错但用户看不懂）；切在代理对中间 = 两段都变 `�`
 * （**没有报错**，读出来是一串乱码音）；切点不推进 = 死循环（卡住不报错）。
 * 三者都不该靠真机试出来，故逐条钉。
 */
class TextSegmenterTest {

    @Test
    fun `短文本不切，原样返回一段`() {
        assertEquals(listOf("你好"), TextSegmenter.split("你好", 100))
        // 恰好等于上限也不切
        assertEquals(listOf("abcde"), TextSegmenter.split("abcde", 5))
    }

    @Test
    fun `空白输入返回空列表，不产生空段`() {
        // 空文本发给服务端多数会 400，故必须在分段层就滤掉
        assertTrue(TextSegmenter.split("", 100).isEmpty())
        assertTrue(TextSegmenter.split("   ", 100).isEmpty())
        assertTrue(TextSegmenter.split("\n\n\t ", 100).isEmpty())
    }

    @Test
    fun `上限非正数直接抛，不静默产出怪结果`() {
        // 配置错误应在边界炸掉，而不是让下游拿到「永远切不完」或「每段为空」
        assertThrows(IllegalArgumentException::class.java) { TextSegmenter.split("abc", 0) }
        assertThrows(IllegalArgumentException::class.java) { TextSegmenter.split("abc", -5) }
    }

    @Test
    fun `每段长度都不超过上限`() {
        val text = "字".repeat(1000)
        val segments = TextSegmenter.split(text, 100)
        assertTrue(segments.all { it.length <= 100 }) { "存在超限段：${segments.map { it.length }}" }
        assertEquals(text, segments.joinToString("")) { "拼接后必须与原文完全一致（不能丢字）" }
    }

    @Test
    fun `优先在段落边界切`() {
        val text = "第一段。\n\n第二段。\n\n第三段。"
        // 上限 12：两段合计 12 字符正好装下，故第一段应含前两个段落，
        // 余下的第三段单独成段。断言的是「切点落在段落边界上」而非某个固定长度。
        val segments = TextSegmenter.split(text, 12)
        assertEquals("第一段。\n\n第二段。\n\n", segments.first())
        assertTrue(segments.first().endsWith("\n\n")) { "切点应落在段落边界（段尾是 \\n\\n）" }
        assertEquals(text, segments.joinToString(""))
    }

    @Test
    fun `句子超长时退到句末标点，标点留在段尾`() {
        val text = "这是第一句话。这是第二句话。这是第三句话。"
        val segments = TextSegmenter.split(text, 20)
        // 段尾应是句号（标点不能被切掉，否则朗读少了收尾）
        assertTrue(segments.dropLast(1).all { it.last() == '。' }) { "段尾丢了句号：$segments" }
        assertEquals(text, segments.joinToString(""))
    }

    @Test
    fun `句子仍超长时退到逗号等次级停顿`() {
        val text = "甲甲甲，乙乙乙，丙丙丙，丁丁丁。"
        val segments = TextSegmenter.split(text, 10)
        assertEquals(text, segments.joinToString(""))
        assertTrue(segments.all { it.length <= 10 })
    }

    @Test
    fun `全无标点时按上限硬切，且不丢字`() {
        val text = "字".repeat(250)
        val segments = TextSegmenter.split(text, 100)
        assertEquals(listOf(100, 100, 50), segments.map { it.length })
        assertEquals(text, segments.joinToString(""))
    }

    @Test
    fun `硬切不切在 UTF-16 代理对中间`() {
        // emoji 占两个 char（代理对）。若硬切正好落在中间，两段都会变成 U+FFFD，
        // 服务端读出来是一串乱码音且**不报错**——这是最隐蔽的失败模式。
        val emoji = "\uD83D\uDE00" // 😀
        val text = "a".repeat(49) + emoji + "b".repeat(49)   // 长度 100
        val segments = TextSegmenter.split(text, 50)          // 切点正好在代理对中间

        // 关键断言：**段边界**不能把代理对劈开。
        // 判据 = 每段的首字符不得是低位代理、尾字符不得是高位代理
        // （段内同时出现高低代理是正常内容，不能拿「段内有高位」误判）。
        segments.forEach { seg ->
            assertFalse(seg.first().isLowSurrogate()) { "段首是孤立低位代理（上一段的尾巴被劈开）：$seg" }
            assertFalse(seg.last().isHighSurrogate()) { "段尾是孤立高位代理（会被渲染成 U+FFFD）：$seg" }
        }
        // emoji 必须完整保留在某一段里，且拼接后与原文一致
        assertEquals(text, segments.joinToString(""))
        assertTrue(segments.any { it.contains(emoji) }) { "emoji 被切开或丢失" }
    }

    @Test
    fun `切点恒推进，长文不会死循环`() {
        // 极端：全是同一标点，且上限极小
        val text = "。".repeat(500)
        val segments = TextSegmenter.split(text, 3)
        assertEquals(text, segments.joinToString(""))
        assertTrue(segments.size >= 167) { "段数异常少，可能切点没推进：${segments.size}" }
    }

    @Test
    fun `拼接后与原文完全一致——整段链路的不丢字保证`() {
        val samples = listOf(
            "中文测试。带标点！还有问号？",
            "Mixed 中英文 text with punctuation.",
            "带\n\n段落\n分隔的文本内容。",
            "\uD83D\uDE00\uD83D\uDE01".repeat(50),
            "字".repeat(5000),
        )
        samples.forEach { text ->
            listOf(50, 100, 300, 3000).forEach { max ->
                assertEquals(text, TextSegmenter.split(text, max).joinToString("")) {
                    "max=$max 时拼回原文不一致（丢字或乱序）"
                }
            }
        }
    }
}
