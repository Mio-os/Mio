package com.mine.minechat.core.domain.prompt.worldbook

import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.core.model.WorldBookEntry
import com.mine.minechat.core.model.WorldInfoPosition
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 阶段 D 行为测试：Kotlin 侧特有语义——偏差兜底（Python 会崩或行为不同的路径）、
 * 模型映射、阶段 F 改写钩子。golden 已覆盖的部分这里只做直白单元断言。
 */
class WorldBookBehaviorTest {

    private fun entry(
        uid: String, keys: List<String> = emptyList(), content: String = "",
        constant: Boolean = false, order: Int = 100, enabled: Boolean = true,
        probability: Int = 100, useProbability: Boolean = false,
        keysecondary: List<String> = emptyList(), selectiveLogic: Int = 0,
        caseSensitive: Boolean = false, matchWholeWords: Boolean = false,
    ) = WorldInfoEntry(
        uid = uid, source = WorldBookSource.CHARACTER, keys = keys, content = content,
        constant = constant, order = order, enabled = enabled,
        probability = probability, useProbability = useProbability,
        keysecondary = keysecondary, selectiveLogic = selectiveLogic,
        caseSensitive = caseSensitive, matchWholeWords = matchWholeWords,
    )

    private fun bucketsOf(vararg character: WorldInfoEntry) =
        WorldBookBuckets(character = character.toList())

    @Test
    fun `array reverse tie on untagged falls back to uid descending`() {
        // Python 对未打标 + array_reverse 是 -字符串 TypeError（真实卡 uid 为 int 才幸存）；
        // Kotlin 定义为 uid 串逆序（golden 避开该路径，此处锁定行为）。
        val merged = WorldBookMerger.merge(
            bucketsOf(entry("a", order = 5), entry("b", order = 5), entry("c", order = 5)),
            strategy = MergeStrategy.CHARACTER_FIRST,
            tieBreak = MergeTieBreak.ARRAY_REVERSE,
        )
        assertEquals(listOf("c", "b", "a"), merged.map { it.uid })
    }

    @Test
    fun `decorator uses ascii word like real st javascript`() {
        // JS/ST 的 \w 为 ASCII：'@@activate中文后缀' 的词元仍是 @@activate → 激活；
        // Python3 unicode \w 会把 '@@activate中文' 整体当词元 → 落到关键词闸门。Kotlin 对齐 JS。
        val e = entry("d1", content = "@@activate中文后缀")
        val (activated, skipped) = WorldBookActivator.activate(listOf(e), "")
        assertEquals(listOf("d1"), activated.map { it.uid })
        assertTrue(skipped.isEmpty())
    }

    @Test
    fun `probability is dead code like python`() {
        // Python activate 的 use_probability/rng 从未被使用 → 概率字段不影响激活。
        val e = entry("p1", keys = listOf("hit"), probability = 0, useProbability = true)
        val activated = WorldBookActivator.activate(listOf(e), "hit here").first
        assertEquals(listOf("p1"), activated.map { it.uid })
    }

    @Test
    fun `merge retags index to final positions`() {
        val chat = WorldInfoEntry(
            uid = "ch", source = WorldBookSource.CHAT, constant = true, order = 1)
        val merged = WorldBookMerger.merge(
            WorldBookBuckets(character = listOf(entry("a", order = 9)), chat = listOf(chat)),
        )
        assertEquals(listOf("ch", "a"), merged.map { it.uid })
        assertEquals(listOf(0, 1), merged.map { it.index }) // 中间打标被最终重打覆盖
    }

    @Test
    fun `collector ignores dormant book flag and maps entry fields`() {
        // 书级 enabled 已退役（ST lorebook JSON 无库级开关；MineChat 休眠字段不消费）：
        // enabled=false 的书照常进桶——本用例是防「书级过滤」复活的回归钉（golden 同步）。
        val on = WorldBook(
            id = "b1", name = "", enabled = true,
            entries = listOf(
                WorldBookEntry(
                    entryId = "u1", title = "T", keys = listOf("k"),
                    content = "C", sortOrder = 7),
            ),
        )
        val off = WorldBook(
            id = "b2", name = "", enabled = false,
            entries = listOf(WorldBookEntry(entryId = "u2")),
        )
        val buckets = WorldBookCollector.collect(listOf(on, off), emptyList())
        assertEquals(mapOf(WorldBookSource.CHARACTER to 2), buckets.stats)
        val e = buckets.character.first()
        assertEquals("u1", e.uid)          // entryId → uid
        assertEquals(7, e.order)           // sortOrder → order
        assertEquals("T", e.title)
        assertEquals(listOf("k"), e.keys)
        assertEquals("C", e.content)
        assertEquals(-1, e.index)          // 未打标
        assertEquals(WorldBookSource.CHARACTER, e.source)
        assertEquals("u2", buckets.character[1].uid) // 休眠开关书不再被整本跳过
    }

    @Test
    fun `position content index are phase f mutation hooks`() {
        // 阶段 F 接线点：宏/WORLD_INFO 正则改写 content、overrides 改写 position、
        // merge 打标 index —— 三处 var 即 Python 就地改写键的对应物。
        val e = entry("m1")
        e.position = WorldInfoPosition.AT_DEPTH
        e.content = "after macro"
        e.index = 42
        assertEquals(WorldInfoPosition.AT_DEPTH, e.position)
        assertEquals("after macro", e.content)
        assertEquals(42, e.index)
    }

    @Test
    fun `split by position always has eight buckets`() {
        val byPos = WorldBookLayout.splitByPosition(emptyList())
        assertEquals(8, byPos.size)
        for (p in WorldInfoPosition.entries) assertTrue(byPos.getValue(p).isEmpty())
    }

    @Test
    fun `format wi quirks`() {
        assertEquals("", WorldBookLayout.formatWi("", "<w>{0}</w>"))   // 空值 → ''
        assertEquals("v", WorldBookLayout.formatWi("v", "   "))        // 空 format → 原样
        assertEquals("a|b|a", WorldBookLayout.formatWi("a", "{0}|b|{0}")) // 全量替换
    }

    @Test
    fun `st name fallbacks`() {
        // 真实配置 strategy='evenly' tie_break='uid_desc'；Python 只特判 'array_reverse'，
        // 其余字符串一律 +idx（NATURAL），未知策略回落 evenly。
        assertEquals(MergeStrategy.EVENLY, MergeStrategy.fromStName(null))
        assertEquals(MergeStrategy.EVENLY, MergeStrategy.fromStName("uid_desc"))
        assertEquals(MergeStrategy.GLOBAL_FIRST, MergeStrategy.fromStName("global_first"))
        assertEquals(MergeTieBreak.NATURAL, MergeTieBreak.fromStName("uid_desc"))
        assertEquals(MergeTieBreak.NATURAL, MergeTieBreak.fromStName(null))
        assertEquals(MergeTieBreak.ARRAY_REVERSE, MergeTieBreak.fromStName("array_reverse"))
    }

    @Test
    fun `recursive activation appends new rounds at end`() {
        val a = entry("A", constant = true, order = 1, content = "甲提到 触发词B")
        val b = entry("B", keys = listOf("触发词B"), order = 2, content = "乙收尾")
        val r = WorldBookActivator.activateRecursive(listOf(a, b), "开场")
        assertEquals(listOf("A", "B"), r.activated.map { it.uid }) // 新增恒在末尾
        assertEquals(2, r.rounds)
        assertTrue(r.skipped.isEmpty())
    }

    // ── matchKeys ST 语义（2026-09-18 匹配核重写锁定；偏差缘由见 WorldBookActivator KDoc）──

    @Test
    fun `plaintext key metachars are literal not regex`() {
        // ST 偏差钉：平文本 key 不再当正则——"a.c" 不命中 "aXc"（Python 参照失真，golden 同步修订）
        val e = entry("m1", keys = listOf("a.c"))
        assertEquals(emptyList<String>(), WorldBookActivator.activate(listOf(e), "aXc").first.map { it.uid })
        assertEquals(listOf("m1"), WorldBookActivator.activate(listOf(e), "等 a.c! 出现").first.map { it.uid })
    }

    @Test
    fun `slash regex key uses own flags and overrides entry options`() {
        // 无 i 旗的正则：caseSensitive=false 也不折叠大小写（正则路径覆盖一切选项，ST :339-342）
        val strict = entry("r1", keys = listOf("/CAT/"))
        assertEquals(emptyList<String>(), WorldBookActivator.activate(listOf(strict), "a cat").first.map { it.uid })
        val loose = entry("r2", keys = listOf("/(CAT|feline)/i"))
        assertEquals(listOf("r2"), WorldBookActivator.activate(listOf(loose), "a cat sat").first.map { it.uid })
        // 正则路径元字符生效（与平文本对照）
        val dot = entry("r3", keys = listOf("/a.c/"))
        assertEquals(listOf("r3"), WorldBookActivator.activate(listOf(dot), "aXc").first.map { it.uid })
    }

    @Test
    fun `invalid or unescaped slash regex form falls back to plaintext`() {
        // 编译失败：ST parseRegexFromString :2843 catch → null → 整串当字面量（含斜杠）
        val bad = entry("b1", keys = listOf("/a(/"))
        assertEquals(listOf("b1"), WorldBookActivator.activate(listOf(bad), "见 /a(/ 原文").first.map { it.uid })
        assertEquals(emptyList<String>(), WorldBookActivator.activate(listOf(bad), "a(").first.map { it.uid })
        // 内嵌未转义斜杠 → 不算正则格式（:2833 拒绝）
        val slash = entry("b2", keys = listOf("/a/b/"))
        assertEquals(listOf("b2"), WorldBookActivator.activate(listOf(slash), "路径 /a/b/ 出现").first.map { it.uid })
        assertEquals(emptyList<String>(), WorldBookActivator.activate(listOf(slash), "ab").first.map { it.uid })
        // 转义斜杠 \/ → 解转义后是合法正则（:2838 只换首个，JS .replace(string) 同）
        val esc = entry("b3", keys = listOf("/a\\/b/"))
        assertEquals(listOf("b3"), WorldBookActivator.activate(listOf(esc), "路径 a/b 出现").first.map { it.uid })
    }

    @Test
    fun `case sensitive entry option`() {
        val ci = entry("c1", keys = listOf("Alice")) // 缺省不敏感：双侧 lowercase
        assertEquals(listOf("c1"), WorldBookActivator.activate(listOf(ci), "hello alice").first.map { it.uid })
        val cs = entry("c2", keys = listOf("Alice"), caseSensitive = true)
        assertEquals(emptyList<String>(), WorldBookActivator.activate(listOf(cs), "hello alice").first.map { it.uid })
        assertEquals(listOf("c2"), WorldBookActivator.activate(listOf(cs), "hello Alice").first.map { it.uid })
    }

    @Test
    fun `whole words single vs multi word keys`() {
        val w = entry("w1", keys = listOf("cat"), matchWholeWords = true)
        assertEquals(emptyList<String>(), WorldBookActivator.activate(listOf(w), "concatenate").first.map { it.uid })
        assertEquals(listOf("w1"), WorldBookActivator.activate(listOf(w), "the cat, sat").first.map { it.uid })
        assertEquals(listOf("w1"), WorldBookActivator.activate(listOf(w), "cat").first.map { it.uid }) // ^…$ 边界
        // 多词 key（含空白）退化为子串（ST :350-353）
        val mw = entry("w2", keys = listOf("black cat"), matchWholeWords = true)
        assertEquals(listOf("w2"), WorldBookActivator.activate(listOf(mw), "the black cats").first.map { it.uid })
    }

    @Test
    fun `secondary keys go through same matchKeys`() {
        // 副关键词与主关键词同一套语义：斜杠正则、旗标自带
        val e = entry("s1", keys = listOf("p"), keysecondary = listOf("/z{2}/i"),
            selectiveLogic = WorldBookActivator.LOGIC_AND_ANY)
        assertEquals(listOf("s1"), WorldBookActivator.activate(listOf(e), "p and ZZ").first.map { it.uid })
        val skipped = WorldBookActivator.activate(listOf(e), "p and z").second
        assertEquals(WorldBookActivator.skipSecondary(0), skipped.single().reason)
    }
}
