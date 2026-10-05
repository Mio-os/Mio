package com.mine.minechat.core.domain.prompt.worldbook

import com.mine.minechat.core.model.WorldInfoPosition
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * StLorebookMapper 行为测试：独立 lorebook 文件（norm_lorebook_entry 键面）与
 * 卡内嵌书（norm_card_entry + card_entry_position 怪癖）两条分流路径的字段归一。
 */
class StLorebookMapperTest {

    private fun stJson(text: String) = Json.parseToJsonElement(text.trimIndent())

    @Test
    fun `lorebook file maps entries object with disable inverted`() {
        val json = stJson("""
            {"name":"主线设定","entries":{
              "3":{"key":["王国","历史"],"keysecondary":["秘闻"],
                   "comment":"王国起源","content":"古老王国……",
                   "constant":false,"selective":true,"selectiveLogic":2,
                   "position":4,"depth":6,"role":1,"order":50,
                   "disable":true,"probability":80,"useProbability":true},
              "7":{"key":["常驻"],"content":"always on","constant":true,"position":0}}}
        """)
        val book = StLorebookMapper.map(json, "wb1", "回落名")
        assertEquals("主线设定", book.name) // JSON name 优先于回落名
        assertEquals(2, book.entries.size)

        val e = book.entries.first()
        assertEquals("3", e.entryId) // 对象键 = uid
        assertEquals("王国起源", e.title)
        assertEquals(listOf("王国", "历史"), e.keys)
        assertEquals(listOf("秘闻"), e.keysecondary)
        assertFalse(e.enabled) // ⚠ disable=true 反语义 → enabled=false
        assertTrue(e.selective)
        assertEquals(2, e.selectiveLogic)
        assertEquals(WorldInfoPosition.AT_DEPTH, e.position) // 数字 position 直存
        assertEquals(6, e.depth)
        assertEquals(1, e.role)
        assertEquals(50, e.sortOrder)
        assertEquals(80, e.probability)
        assertTrue(e.useProbability)

        val c = book.entries[1]
        assertTrue(c.constant)
        assertTrue(c.enabled) // 无 disable 键 → 缺省启用
        assertEquals(WorldInfoPosition.BEFORE, c.position)
        assertEquals(100, c.sortOrder) // order 缺省 100
    }

    @Test
    fun `lorebook name falls back when blank and entries array supported`() {
        val json = stJson("""
            {"name":"  ","entries":[
              {"uid":"9","key":["k"],"content":"c"}]}
        """)
        val book = StLorebookMapper.map(json, "wb2", "回落名")
        assertEquals("回落名", book.name)
        assertEquals("9", book.entries.single().entryId) // 数组形态 uid 取条目键
    }

    @Test
    fun `card embedded book uses card keys and position quirk`() {
        val json = stJson("""
            {"character_book":{"name":"卡内书","entries":[
              {"id":"e1","keys":["a"],"secondary_keys":["b"],"comment":"标题",
               "content":"正文","enabled":false,"insertion_order":7,
               "position":"before_char",
               "extensions":{"selectiveLogic":3,"position":4,"depth":2,
                             "role":2,"probability":60,"useProbability":true}},
              {"id":"e2","keys":["x"],"content":"y","position":0}]}}
        """)
        val book = StLorebookMapper.map(json, "wb3", "回落名")
        assertEquals("卡内书", book.name)

        val e1 = book.entries[0]
        assertEquals("e1", e1.entryId)
        assertEquals(listOf("a"), e1.keys)
        assertEquals(listOf("b"), e1.keysecondary)
        assertFalse(e1.enabled) // 卡格式 enabled 直读
        assertEquals(7, e1.sortOrder) // insertion_order
        // extensions.position(int) 优先于字符串 position
        assertEquals(WorldInfoPosition.AT_DEPTH, e1.position)
        assertEquals(3, e1.selectiveLogic)
        assertEquals(2, e1.depth)
        assertEquals(2, e1.role)
        assertEquals(60, e1.probability)
        assertTrue(e1.useProbability)

        // ST 怪癖：卡格式数字 position=0 ≠ 'before_char' → 判 AFTER
        assertEquals(WorldInfoPosition.AFTER, book.entries[1].position)
        assertTrue(book.entries[1].enabled) // enabled 缺省 true
    }

    @Test
    fun `match options read from extensions on both import paths`() {
        // ST originalWIDataKeyMap / convertCharacterBook：case_sensitive / match_whole_words 存 extensions.*
        val lore = stJson("""
            {"entries":{"1":{"key":["k"],"content":"c",
              "extensions":{"case_sensitive":true,"match_whole_words":true}}}}
        """)
        val le = StLorebookMapper.map(lore, "wb4").entries.single()
        assertTrue(le.caseSensitive)
        assertTrue(le.matchWholeWords)

        val card = stJson("""
            {"character_book":{"entries":[
              {"id":"e1","keys":["a"],"content":"b","extensions":{"case_sensitive":true}},
              {"id":"e2","keys":["a"],"content":"b"}]}}
        """)
        val entries = StLorebookMapper.map(card, "wb5").entries
        assertTrue(entries[0].caseSensitive)
        assertFalse(entries[0].matchWholeWords)
        assertFalse(entries[1].caseSensitive) // 缺失/null → false（≡ ST 全局默认）
    }
}
