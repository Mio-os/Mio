package com.mine.minechat.feature.chat.message

import com.mine.minechat.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.minechat.core.domain.prompt.regex.DisplayRegexTransformer
import com.mine.minechat.core.domain.prompt.regex.DisplaySkinFingerprints
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.RegexScope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * 换肤逐 part 缓存锁定（[DisplayRegexPartCache] / [transformPartsCached]，2026-10-07 立；
 * 2026-10-10 快照层键改造：求值器实例身份 → 宏指纹值、脚本表 → 脚本指纹值）：
 *
 *  - **对拍等价**：缓存路 ≡ [DisplayRegexTransformer.transformParts] 现算路（角色 × 深度 ×
 *    part 类型 × 脚本形态 × 求值器在环）——防「静默旧皮」的唯一手段：换肤 bug 屏上不可见成因；
 *  - **命中证明**：同输入二调 = **同结果实例**（现算必是新 copy 实例 ⇒ 同实例 ⇔ 命中）；
 *  - **流式前缀**：尾 part 内容变 ⇒ 前缀结果实例跨帧恒等、尾部现算（核心收益场景）；
 *  - **滚回冷重组**：DB 回读的新 part 实例（结构相等）照样命中；
 *  - **键完备性失效**：脚本指纹 / 宏指纹 / 角色 / 深度窗口 / part 类型——任一变 ⇒ 重算
 *    不串旧皮（含「同内容异类型不撞键」反例：Text 与 Thinking 同内容并存按各自路由）；
 *  - **宏定格（指纹语义）**：上下文值恒定的**新求值器实例**照样命中（值指纹而非实例身份——
 *    Home 往返/重启即此形态）；上下文值变（{{char}} 改名）⇒ 指纹变 ⇒ 重算刷新；
 *  - 空表短路原列表实例、无变化恒等条目、LRU 超容逐出（值等 + 实例换新）。
 */
class DisplayRegexPartCacheTest {

    @BeforeEach
    fun reset() = DisplayRegexPartCache.clearForTest()

    private fun script(
        name: String = "s",
        find: String,
        replace: String = "",
        placement: List<RegexPlacement> = emptyList(),
        markdownOnly: Boolean = false,
        promptOnly: Boolean = false,
        minDepth: Int? = null,
        maxDepth: Int? = null,
    ) = RegexScript(
        id = name, name = name, findRegex = find, replaceString = replace,
        placement = placement, scope = RegexScope.GLOBAL,
        markdownOnly = markdownOnly, promptOnly = promptOnly,
        minDepth = minDepth, maxDepth = maxDepth,
    )

    /** 聊天双位（多数用例的生效位）。 */
    private val bothChat = listOf(RegexPlacement.USER_INPUT, RegexPlacement.AI_OUTPUT)

    private fun stampOf(scripts: List<RegexScript>) = DisplaySkinFingerprints.scriptsStamp(scripts)

    private fun textOf(part: ChatMessagePart): String =
        (part as ChatMessagePart.Text).content

    // ── 对拍等价：缓存路 ≡ 现算路 ──

    @Test
    fun `cached equals pure transformParts for corpus`() {
        val scripts = listOf(
            script(find = "好", replace = "棒", placement = bothChat),
            script(name = "r", find = "X", replace = "R", placement = listOf(RegexPlacement.REASONING)),
            script(name = "u", find = "U", replace = "你", placement = listOf(RegexPlacement.USER_INPUT)),
            script(name = "d", find = "深", replace = "浅", placement = bothChat, minDepth = 2),
            script(name = "md", find = "M", replace = "N", placement = bothChat, markdownOnly = true),
            script(name = "po", find = "P", replace = "Q", placement = bothChat, promptOnly = true),
        )
        val parts = listOf(
            ChatMessagePart.Text("好一句话深 MP"),
            ChatMessagePart.Thinking("X 思考深"),
            ChatMessagePart.Tool("t", content = "好"),
            ChatMessagePart.Image("file://a.png"),
        )
        val stamp = stampOf(scripts)
        for (role in listOf(ChatRole.Assistant, ChatRole.User)) {
            for (depth in listOf(0, 1, 3)) {
                for (evaluator in listOf(null, DisplayMacroEvaluator())) {
                    val cached = transformPartsCached(
                        role, parts, depth, scripts, stamp, evaluator?.contextStamp.orEmpty(), evaluator,
                    ).parts
                    val pure = DisplayRegexTransformer.transformParts(
                        role, parts, depth, scripts,
                        macroEval = evaluator?.let { ev -> { t: String -> ev.eval(t) } },
                    )
                    assertEquals(pure, cached)
                }
            }
        }
    }

    // ── 命中证明：同输入二调 = 同结果实例 ──

    @Test
    fun `second call returns cached result instance`() {
        val scripts = listOf(script(find = "a", replace = "b", placement = bothChat))
        val parts = listOf<ChatMessagePart>(ChatMessagePart.Text("aaa"))
        val first = transformPartsCached(ChatRole.Assistant, parts, 0, scripts, stampOf(scripts), "").parts
        val second = transformPartsCached(ChatRole.Assistant, parts, 0, scripts, stampOf(scripts), "").parts
        assertEquals("baa", textOf(first[0])) // 无 g 旗标 = 只换首处（ST 默认语义，core 测试已锁）
        assertSame(first[0], second[0]) // 现算会 part.copy → 新实例；同实例 ⇔ 缓存命中
    }

    // ── 流式前缀：尾变、前缀恒等（核心收益场景）──

    @Test
    fun `streaming tail changes while prefix instances stay stable`() {
        val scripts = listOf(script(find = "a", replace = "b", placement = bothChat))
        val stamp = stampOf(scripts)
        val p1 = ChatMessagePart.Text("a1")
        val p2 = ChatMessagePart.Text("a2")
        val p3 = ChatMessagePart.Thinking("a3")
        val frame1 = transformPartsCached(
            ChatRole.Assistant, listOf(p1, p2, p3, ChatMessagePart.Text("t4a")), 0, scripts, stamp, "",
        ).parts
        val frame2 = transformPartsCached(
            ChatRole.Assistant, listOf(p1, p2, p3, ChatMessagePart.Text("t4b")), 0, scripts, stamp, "",
        ).parts
        assertSame(frame1[0], frame2[0]) // 前缀命中：跨帧同实例（零现算）
        assertSame(frame1[1], frame2[1])
        assertSame(frame1[2], frame2[2])
        assertNotSame(frame1[3], frame2[3]) // 尾部内容变 → 新键 → 现算（新实例）
        assertEquals("t4b", textOf(frame2[3]))
        assertEquals("b1", textOf(frame1[0]))
    }

    // ── 滚回冷重组：同内容新实例（结构相等）照样命中 ──

    @Test
    fun `cold rebind with fresh equal instance still hits`() {
        val scripts = listOf(script(find = "a", replace = "b", placement = bothChat))
        val stamp = stampOf(scripts)
        transformPartsCached(ChatRole.Assistant, listOf(ChatMessagePart.Text("a")), 0, scripts, stamp, "")
        val freshFromDb = ChatMessagePart.Text("a") // DB 回读的新对象，与上文结构相等
        val out = transformPartsCached(ChatRole.Assistant, listOf(freshFromDb), 0, scripts, stamp, "").parts
        assertEquals(ChatMessagePart.Text("b"), out[0])
        val again = transformPartsCached(ChatRole.Assistant, listOf(ChatMessagePart.Text("a")), 0, scripts, stamp, "").parts
        assertSame(out[0], again[0]) // 三次调用（两种实例形态）共享受缓存值
    }

    // ── 键完备性：任一要素变 ⇒ 失效重算（防静默旧皮）──

    @Test
    fun `script content change invalidates via stamp`() {
        val parts = listOf<ChatMessagePart>(ChatMessagePart.Text("a"))
        val s1 = listOf(script(find = "a", replace = "b", placement = bothChat))
        val s2 = listOf(script(find = "a", replace = "c", placement = bothChat))
        assertNotSame(stampOf(s1), stampOf(s2)) // 脚本内容变 ⇒ 指纹变（快照层键分量）
        assertEquals("b", textOf(transformPartsCached(ChatRole.Assistant, parts, 0, s1, stampOf(s1), "").parts[0]))
        assertEquals("c", textOf(transformPartsCached(ChatRole.Assistant, parts, 0, s2, stampOf(s2), "").parts[0]))
    }

    @Test
    fun `role and depth are part of the key`() {
        val userOnly = listOf(script(find = "a", replace = "U", placement = listOf(RegexPlacement.USER_INPUT)))
        val deep = listOf(script(name = "d", find = "a", replace = "D", placement = bothChat, minDepth = 2))
        val parts = listOf<ChatMessagePart>(ChatMessagePart.Text("a"))
        assertEquals("U", textOf(transformPartsCached(ChatRole.User, parts, 0, userOnly, stampOf(userOnly), "").parts[0]))
        assertSame(parts[0], transformPartsCached(ChatRole.Assistant, parts, 0, userOnly, stampOf(userOnly), "").parts[0]) // 角色换 → 原实例
        assertEquals("D", textOf(transformPartsCached(ChatRole.Assistant, parts, 2, deep, stampOf(deep), "").parts[0]))
        assertSame(parts[0], transformPartsCached(ChatRole.Assistant, parts, 0, deep, stampOf(deep), "").parts[0]) // 窗口外 → 原实例
    }

    @Test
    fun `macro stamp is part of the key and macros flow through`() {
        val ev1 = DisplayMacroEvaluator()
        ev1.update(assistantName = "甲", userName = "u", persona = "", modelName = "m", chatId = "c1", messages = emptyList())
        val ev2 = DisplayMacroEvaluator()
        ev2.update(assistantName = "乙", userName = "u", persona = "", modelName = "m", chatId = "c1", messages = emptyList())
        val ev3 = DisplayMacroEvaluator() // 与 ev1 同上下文值的新实例（Home 往返/重启形态）
        ev3.update(assistantName = "甲", userName = "u", persona = "", modelName = "m", chatId = "c1", messages = emptyList())
        val scripts = listOf(script(find = "a", replace = "{{char}}", placement = bothChat))
        val parts = listOf<ChatMessagePart>(ChatMessagePart.Text("a"))
        assertEquals("甲", textOf(transformPartsCached(ChatRole.Assistant, parts, 0, scripts, stampOf(scripts), ev1.contextStamp, ev1).parts[0]))
        assertEquals("乙", textOf(transformPartsCached(ChatRole.Assistant, parts, 0, scripts, stampOf(scripts), ev2.contextStamp, ev2).parts[0])) // 上下文值变 → 指纹变 → 不互串
        // 值指纹而非实例身份：ev3 是全新实例但五值同 ev1 ⇒ 命中 ev1 的定格烘焙
        assertEquals(ev1.contextStamp, ev3.contextStamp)
        assertEquals("甲", textOf(transformPartsCached(ChatRole.Assistant, parts, 0, scripts, stampOf(scripts), ev3.contextStamp, ev3).parts[0]))
    }

    @Test
    fun `same content different part type never collide`() {
        // Text 走 AI_OUTPUT、Thinking 恒 REASONING：同内容 "X" 两类型并存，皮肤按各自路由——
        // 若键漏 part 类型（只按内容）会撞键，把 Text 的皮肤串给 Thinking
        val scripts = listOf(script(name = "o", find = "X", replace = "OUT", placement = listOf(RegexPlacement.AI_OUTPUT)))
        val parts = listOf<ChatMessagePart>(ChatMessagePart.Text("X"), ChatMessagePart.Thinking("X"))
        val out = transformPartsCached(ChatRole.Assistant, parts, 0, scripts, stampOf(scripts), "").parts
        assertEquals("OUT", textOf(out[0]))
        assertSame(parts[1], out[1])
    }

    // ── 空表短路 / 无变化恒等条目 / LRU ──

    @Test
    fun `empty scripts returns the same list instance`() {
        val parts = listOf(ChatMessagePart.Text("a"))
        assertSame(parts, transformPartsCached(ChatRole.Assistant, parts, 0, emptyList(), "s", "").parts)
    }

    @Test
    fun `no-op script keeps original instance and caches the identity entry`() {
        val scripts = listOf(script(find = "zzz", replace = "b", placement = bothChat)) // find 不命中
        val part = ChatMessagePart.Text("a")
        val parts = listOf<ChatMessagePart>(part)
        val out1 = transformPartsCached(ChatRole.Assistant, parts, 0, scripts, stampOf(scripts), "")
        assertSame(part, out1.parts[0])
        assertTrue(out1.fresh.isNotEmpty()) // 恒等条目也走记账（落盘免重算）
        assertSame(part, transformPartsCached(ChatRole.Assistant, parts, 0, scripts, stampOf(scripts), "").parts[0]) // 恒等条目命中
    }

    @Test
    fun `lru evicts beyond max entries keeping value semantics`() {
        val scripts = listOf(script(find = "a", replace = "b", placement = bothChat))
        val stamp = stampOf(scripts)
        val role = ChatRole.Assistant
        val first = listOf(ChatMessagePart.Text("a-0"))
        val out0 = transformPartsCached(role, first, 0, scripts, stamp, "").parts[0]
        repeat(DisplayRegexPartCache.MAX_ENTRIES) { i ->
            transformPartsCached(role, listOf(ChatMessagePart.Text("a-${i + 1}")), 0, scripts, stamp, "")
        }
        val recomputed = transformPartsCached(role, first, 0, scripts, stamp, "").parts[0]
        assertEquals(out0, recomputed) // 值语义不回退
        assertNotSame(out0, recomputed) // 但头号已被逐出 → 现算新实例
        val lastParts = listOf(ChatMessagePart.Text("a-${DisplayRegexPartCache.MAX_ENTRIES}"))
        val outLast = transformPartsCached(role, lastParts, 0, scripts, stamp, "").parts[0]
        assertSame(outLast, transformPartsCached(role, lastParts, 0, scripts, stamp, "").parts[0]) // 最新仍在缓存
    }
}
