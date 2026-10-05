package com.mine.minechat.core.domain.prompt.worldbook

import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.core.model.WorldBookEntry
import com.mine.minechat.core.model.WorldInfoPosition
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/**
 * ST 世界书导入 mapper：SillyTavern lorebook JSON 树 → 归一化 [WorldBook]。
 *
 * 权威语义 = st_pipeline/worldinfo.py 的两个 norm 函数（导入格式二选一，按键面分流）：
 *  - **独立 lorebook 文件**（根含 `entries`，norm_lorebook_entry）：entries 为
 *    `{uid: {...}}` 对象（数组也兼容，uid 取条目 `uid` 键或下标）；键面
 *    key/keysecondary/comment/order/position（**数字**）/disable（**反语义**：
 *    enabled = !disable）/depth/role/probability/useProbability；
 *  - **卡内嵌书**（根或 `data` 下含 `character_book`，norm_card_entry）：键面
 *    keys/secondary_keys/enabled（缺省 true）/insertion_order，position 走
 *    card_entry_position：extensions.position(int) 优先，否则字符串映射
 *    （before_char=0 / after_char=1），**数字 position 一律判 AFTER**（ST 怪癖：
 *    数字 0 ≠ 'before_char'），扩展字段（selectiveLogic/depth/role/probability/
 *    useProbability）读 extensions.*。
 *
 * 条目级匹配选项 caseSensitive / matchWholeWords 两种格式同读
 * `extensions.case_sensitive` / `extensions.match_whole_words`（ST originalWIDataKeyMap /
 * convertCharacterBook L5533-5534 同键面；null/缺失 → false ≡ ST 全局默认）。
 *
 * 归属（ownerAssistantId）与库级开关不在 JSON 里，由调用方（VM）按落点 copy 覆写。
 */
object StLorebookMapper {

    /**
     * @param root 文件根 JSON；@param bookId 新分配的库 id；
     * @param fallbackName JSON 无 name（或空白）时的回落名（调用方保证非空白）。
     */
    fun map(root: JsonElement, bookId: String, fallbackName: String = ""): WorldBook {
        val obj = root.jsonObject
        val cardBook = obj["character_book"] as? JsonObject
            ?: (obj["data"] as? JsonObject)?.get("character_book") as? JsonObject
        val book = cardBook ?: obj
        val raw = rawEntries(book["entries"])
        val entries = if (cardBook != null) {
            raw.map { cardEntryOf(it) }
        } else {
            raw.map { loreEntryOf(it) }
        }
        return WorldBook(
            id = bookId,
            name = book.strOrNull("name")?.ifBlank { null } ?: fallbackName,
            entries = entries,
        )
    }

    /** entries 容器归一：对象（键=uid）或数组（uid 取条目内键，缺省用下标）。 */
    private fun rawEntries(el: JsonElement?): List<Pair<String, JsonObject>> = when (el) {
        is JsonObject -> el.entries.mapNotNull { (uid, v) ->
            (v as? JsonObject)?.let { uid to it }
        }
        is JsonArray -> el.mapIndexedNotNull { i, v ->
            val o = v as? JsonObject ?: return@mapIndexedNotNull null
            (o.strOrNull("uid") ?: i.toString()) to o
        }
        else -> emptyList()
    }

    /** 独立 lorebook 条目（norm_lorebook_entry）：position 数字直存、disable 反语义。 */
    private fun loreEntryOf(raw: Pair<String, JsonObject>) = WorldBookEntry(
        entryId = raw.first,
        title = raw.second.strOrNull("comment") ?: "",
        keys = raw.second.strList("key"),
        keysecondary = raw.second.strList("keysecondary"),
        content = raw.second.strOrNull("content") ?: "",
        // ⚠ disable 是反的（worldinfo.py：enabled = not disable）
        enabled = !(raw.second.boolOrNull("disable") ?: false),
        constant = raw.second.boolOrNull("constant") ?: false,
        selective = raw.second.boolOrNull("selective") ?: false,
        selectiveLogic = raw.second.intOrNull("selectiveLogic") ?: 0,
        position = raw.second.intOrNull("position")
            ?.let(WorldInfoPosition::fromCode) ?: WorldInfoPosition.AFTER,
        depth = raw.second.intOrNull("depth") ?: 4,
        role = raw.second.intOrNull("role") ?: 0,
        sortOrder = raw.second.intOrNull("order") ?: 100,
        probability = raw.second.intOrNull("probability") ?: 100,
        useProbability = raw.second.boolOrNull("useProbability") ?: false,
        // 匹配选项（ST originalWIDataKeyMap：lorebook 文件同样存 extensions.*；null/缺失 → false ≡ ST 全局默认）
        caseSensitive = raw.second.ext()?.boolOrNull("case_sensitive") ?: false,
        matchWholeWords = raw.second.ext()?.boolOrNull("match_whole_words") ?: false,
    )

    /** 卡内嵌书条目（norm_card_entry + card_entry_position）：扩展字段读 extensions.*。 */
    private fun cardEntryOf(raw: Pair<String, JsonObject>): WorldBookEntry {
        val e = raw.second
        val x = e["extensions"] as? JsonObject
        return WorldBookEntry(
            entryId = e.strOrNull("id") ?: raw.first,
            title = e.strOrNull("comment") ?: e.strOrNull("name") ?: "",
            keys = e.strList("keys"),
            keysecondary = e.strList("secondary_keys"),
            content = e.strOrNull("content") ?: "",
            enabled = e.boolOrNull("enabled") ?: true,
            constant = e.boolOrNull("constant") ?: false,
            selective = e.boolOrNull("selective") ?: false,
            selectiveLogic = x?.intOrNull("selectiveLogic") ?: 0,
            position = cardPositionOf(e, x),
            depth = x?.intOrNull("depth") ?: 4,
            role = x?.intOrNull("role") ?: 0,
            sortOrder = e.intOrNull("insertion_order") ?: 100,
            probability = x?.intOrNull("probability") ?: 100,
            useProbability = x?.boolOrNull("useProbability") ?: false,
            // 匹配选项（ST convertCharacterBook L5533-5534：extensions.case_sensitive / match_whole_words；null → false ≡ ST 全局默认）
            caseSensitive = x?.boolOrNull("case_sensitive") ?: false,
            matchWholeWords = x?.boolOrNull("match_whole_words") ?: false,
        )
    }

    /**
     * 卡格式 position 判定（worldinfo.py card_entry_position，严格照 ST 源码）：
     * extensions.position(int) 优先；否则字符串 'before_char'→BEFORE、其余→AFTER；
     * 数字 position（含 0）落到 AFTER——数字 0 ≠ 'before_char' 的 ST 怪癖。
     */
    private fun cardPositionOf(e: JsonObject, x: JsonObject?): WorldInfoPosition {
        x?.intOrNull("position")?.let { return WorldInfoPosition.fromCode(it) }
        return when ((e["position"] as? JsonPrimitive)?.contentOrNull) {
            "before_char" -> WorldInfoPosition.BEFORE
            else -> WorldInfoPosition.AFTER
        }
    }

    private fun JsonObject.strOrNull(key: String) =
        (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.boolOrNull(key: String) =
        (this[key] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.intOrNull(key: String) = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.ext() = this["extensions"] as? JsonObject
    private fun JsonObject.strList(key: String) = (this[key] as? JsonArray).orEmpty()
        .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
}
