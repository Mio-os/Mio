package com.mine.mio.feature.chat.message

import com.mine.mio.feature.chat.pipeline.DisplayRegexPartCache
import com.mine.mio.feature.chat.pipeline.sameSkinnedShape
import com.mine.mio.feature.chat.pipeline.skinnedPartsIfCached
import com.mine.mio.feature.chat.pipeline.transformPartsCached
import com.mine.mio.core.domain.prompt.regex.DisplaySkinFingerprints
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.RegexScope
import com.mine.mio.core.model.RegexScript
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// 异步换肤入口纯函数部分锁定（skinnedPartsIfCached / sameSkinnedShape / 缓存路对拍）：
// 初值「命中即皮肤、未命中即原文」且未命中计数准确；流式续接只在纯追加时沿用旧皮，绝不错版。
class DisplaySkinTest {

    @BeforeEach
    fun reset() = DisplayRegexPartCache.clearForTest()

    private fun script(
        name: String = "skin",
        find: String,
        replace: String = "",
    ) = RegexScript(
        id = name, name = name, findRegex = find, replaceString = replace,
        placement = listOf(RegexPlacement.USER_INPUT, RegexPlacement.AI_OUTPUT),
        scope = RegexScope.GLOBAL,
    )

    // 真实脚本表指纹（快照层键分量）。
    private fun stampOf(scripts: List<RegexScript>) = DisplaySkinFingerprints.scriptsStamp(scripts)

    private fun text(content: String) = ChatMessagePart.Text(content)

    // ── 初值：命中即皮肤、未命中即原文 ──

    @Test
    fun `empty scripts transform keeps same list instance with no fresh entries`() {
        val parts = listOf(text("a"), text("b"))
        val r = transformPartsCached(ChatRole.Assistant, parts, 0, emptyList(), "s", "")
        assertSame(parts, r.parts)
        assertTrue(r.fresh.isEmpty())
    }

    @Test
    fun `cold cache keeps raw instances and counts every part as missing`() {
        val parts = listOf(text("<x>a</x>"), text("<x>b</x>"))
        val scripts = listOf(script(find = "<x>(.*?)</x>", replace = "[$1]"))
        val r = skinnedPartsIfCached(ChatRole.Assistant, parts, 0, stampOf(scripts), "")
        assertEquals(2, r.missing)
        assertSame(parts[0], r.parts[0]) // 未命中 = 原实例（原文先上屏）
        assertSame(parts[1], r.parts[1])
    }

    @Test
    fun `warm cache serves skinned instances with zero missing`() {
        val scripts = listOf(script(find = "<x>(.*?)</x>", replace = "[$1]"))
        val parts = listOf(text("<x>a</x>"), text("<x>b</x>"))
        val skinned = transformPartsCached(ChatRole.Assistant, parts, 0, scripts, stampOf(scripts), "").parts
        val r = skinnedPartsIfCached(ChatRole.Assistant, parts, 0, stampOf(scripts), "")
        assertEquals(0, r.missing)
        assertSame(skinned[0], r.parts[0])
        assertEquals("[a]", (r.parts[0] as ChatMessagePart.Text).content)
    }

    @Test
    fun `streaming tail is the only missing part while prefix stays cached`() {
        val scripts = listOf(script(find = "x", replace = "y"))
        val stamp = stampOf(scripts)
        val prefix = text("hello x")
        val grown = text("hello x and more x")
        transformPartsCached(ChatRole.Assistant, listOf(prefix), 0, scripts, stamp, "") // 前缀已算过
        val r = skinnedPartsIfCached(ChatRole.Assistant, listOf(prefix, grown), 0, stamp, "")
        assertEquals(1, r.missing)
        assertEquals("hello y", (r.parts[0] as ChatMessagePart.Text).content) // 前缀 = 皮肤
        assertSame(grown, r.parts[1]) // 尾部 = 原文（后台补）
    }

    @Test
    fun `closed thinking is skipped until its actual content is requested`() {
        val scripts = listOf(script(find = "x", replace = "y"))
        val stamp = stampOf(scripts)
        val thinking = ChatMessagePart.Thinking("x")
        val parts = listOf(thinking, text("x"))
        val body = transformPartsCached(ChatRole.Assistant, parts, 0, scripts, stamp, "", includeThinking = false)
        assertSame(thinking, body.parts.first())
        assertEquals(listOf(1), body.fresh.map { it.index })
        assertEquals(0, skinnedPartsIfCached(ChatRole.Assistant, parts, 0, stamp, "", includeThinking = false).missing)
        assertEquals(1, skinnedPartsIfCached(ChatRole.Assistant, listOf(thinking), 0, stamp, "").missing)
    }

    // ── 流式续接判据（sameSkinnedShape） ──

    @Test
    fun `streaming shape accepts identical prefix with pure append tail`() {
        val prefix = text("hello y")
        val prev = listOf(prefix, text("tail skin"))
        val next = listOf(prefix, text("tail skin + delta"))
        assertTrue(sameSkinnedShape(prev, next))
    }

    @Test
    fun `shape rejects version switch with rewritten content`() {
        // 版本切换 = 同一 part 位置换成**另一版本文本**（非纯追加）⇒ 回落原文，绝不错版
        val prev = listOf(text("version A body"))
        val next = listOf(text("version B body"))
        assertFalse(sameSkinnedShape(prev, next))
    }

    @Test
    fun `shape rejects content rewrite even when old text is a suffix`() {
        assertFalse(sameSkinnedShape(listOf(text("tail skin")), listOf(text("rewritten tail skin"))))
    }

    @Test
    fun `shape rejects size change and tail type change`() {
        assertFalse(sameSkinnedShape(listOf(text("a")), listOf(text("a"), text("b"))))
        assertFalse(sameSkinnedShape(emptyList(), emptyList()))
        assertFalse(
            sameSkinnedShape(
                listOf(text("a"), ChatMessagePart.Thinking("t")),
                listOf(text("a"), text("t")),
            ),
        )
    }
}
