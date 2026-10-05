package com.mine.minechat.core.domain.prompt.worldbook

import com.mine.minechat.core.domain.prompt.card.CharacterCardAssetMapper
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.core.model.WorldBookEntry
import com.mine.minechat.core.model.WorldInfoPosition
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * StLorebookWriter 往返测试：两键面各自「导出 → 再导入」无损——
 * 独立面回 [StLorebookMapper]，卡内嵌面回 [CharacterCardAssetMapper]（角色卡导入实际路径）
 * 与 StLorebookMapper 卡分支（两条读取路径都要认得回去）。
 * 覆盖点：disable 反语义、8 位置码（含 BEFORE=0 绕开卡面「数字 0 判 AFTER」怪癖、
 * OUTLET=7 超出字符串面表达力靠 extensions.position 存活）、概率/匹配选项扩展。
 */
class StLorebookWriterTest {

    private val fullEntry = WorldBookEntry(
        entryId = "3",
        title = "王国起源",
        keys = listOf("王国", "历史"),
        keysecondary = listOf("秘闻"),
        content = "古老王国……",
        enabled = false,
        constant = false,
        selective = true,
        selectiveLogic = 2,
        position = WorldInfoPosition.AT_DEPTH,
        depth = 6,
        role = 1,
        sortOrder = 50,
        probability = 80,
        useProbability = true,
        caseSensitive = true,
        matchWholeWords = true,
    )

    // 全缺省条目：验证默认值域（depth=4/role=0/order=100/probability=100）写读对称
    private val defaultEntry = WorldBookEntry(
        entryId = "7",
        keys = listOf("常驻"),
        content = "always on",
        constant = true,
        position = WorldInfoPosition.BEFORE,
    )

    // BEFORE 之外的位置码：卡面字符串只能表达 before/after_char，权威码走 extensions.position
    private val outletEntry = WorldBookEntry(
        entryId = "9",
        keys = listOf("输出"),
        content = "outlet",
        position = WorldInfoPosition.OUTLET,
    )

    private val book = WorldBook(id = "wb1", name = "主线设定", entries = listOf(fullEntry, defaultEntry, outletEntry))

    @Test
    fun `standalone face round-trips through mapper`() {
        val reimported = StLorebookMapper.map(StLorebookWriter.toJson(book), book.id, "回落名")
        assertEquals(book, reimported) // entryId=对象键、disable 反语义、数字 position 全量存活
    }

    @Test
    fun `card face round-trips through card asset mapper`() {
        val data = buildJsonObject { put("character_book", StLorebookWriter.toCardBookJson(book)) }
        val imported = CharacterCardAssetMapper.bookOf(data, "卡名")
        assertEquals(book.name, imported?.name)
        assertEquals(book.entries, imported?.entries)
    }

    @Test
    fun `card face also round-trips through lorebook mapper card branch`() {
        val root = buildJsonObject { put("character_book", StLorebookWriter.toCardBookJson(book)) }
        val reimported = StLorebookMapper.map(root, book.id, "回落名")
        assertEquals(book, reimported)
    }

    @Test
    fun `pretty json text parses back identically`() {
        val text = StLorebookWriter.toPrettyJson(book)
        val reimported = StLorebookMapper.map(Json.parseToJsonElement(text), book.id)
        assertEquals(book, reimported)
    }

    @Test
    fun `st native shape - numeric uid in standalone and numeric id in card face`() {
        // ST 原生面实证（sample-book.json 条目内 uid:0 / 真实卡内嵌条目 id:0/1 皆数字）：
        // entryId 可解析 → 独立面写数字 uid、卡面写数字 id；mapper 读 content 拉平，往返不破
        val loreEntry = StLorebookWriter.toJson(book)["entries"]!!.jsonObject["3"]!!.jsonObject
        assertEquals(3, loreEntry["uid"]?.jsonPrimitive?.int)
        val cardEntry = StLorebookWriter.toCardBookJson(book)["entries"]!!.jsonArray[0].jsonObject
        assertEquals(3, cardEntry["id"]?.jsonPrimitive?.int)
    }
}
