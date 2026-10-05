package com.mine.minechat.core.domain.prompt.worldbook

import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.core.model.WorldBookEntry
import com.mine.minechat.core.model.WorldInfoPosition
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * ST 世界书导出 writer：归一化 [WorldBook] → SillyTavern lorebook JSON，
 * [StLorebookMapper] 的反方向（键名 = 其正向读取面，保证「导出 → 再导入」往返无损）。
 * 一 writer 两键面（镜像 mapper 的两个 norm 分流）：
 *  - [toJson] / [toPrettyJson]：**独立 lorebook 文件面**（norm_lorebook_entry）——entries 为
 *    以 entryId 为键的对象 map（uid 往返无损）、条目内带数字 `uid`（ST 原生导出实证，
 *    entryId 可解析才写）、`disable` 反语义写（= !enabled）、position 直写数字码、排序键 `order`；
 *  - [toCardBookJson]：**卡内嵌面**（norm_card_entry，供 CharacterCardWriter 消费）——
 *    entries 为数组、`id` 可解析写数字（真实 ST 卡实证 id:0/1 数字面）、`enabled` 直读、
 *    排序键 `insertion_order`、扩展字段进 `extensions.*`；
 *    position **双写**：extensions.position 数字码是权威读取面（自家解析数字优先 →
 *    8 个位置码全无损），entry 级字符串 'before_char'/'after_char' 给 ST 兼容
 *    （BEFORE 之外的码在字符串面近似为 after_char——真实 ST 导出同款双写手法，
 *    TGv3.2 卡实证 position:"after_char" + extensions.position:4 并存）。
 *
 * 布尔/整数全量直写（writer 不做缺省判别，保真优先——StRegexWriter 同款原则）；
 * 书名恒写（mapper 侧 JSON name 非空白即优先于回落名）。
 */
object StLorebookWriter {

    private val prettyJson = Json { prettyPrint = true }

    /** 完整独立 lorebook JSON 文本（prettyPrint，对齐 StPresetExporter 导出形态）。 */
    fun toPrettyJson(book: WorldBook): String =
        prettyJson.encodeToString(JsonObject.serializer(), toJson(book))

    /** 独立 lorebook 面 → JSON 树（全局书导出消费）。 */
    fun toJson(book: WorldBook): JsonObject = buildJsonObject {
        put("name", book.name)
        put(
            "entries",
            buildJsonObject { book.entries.forEach { e -> put(e.entryId, loreEntryOf(e)) } },
        )
    }

    /** 卡内嵌面 → `character_book` JSON 树（角色卡导出消费）。 */
    fun toCardBookJson(book: WorldBook): JsonObject = buildJsonObject {
        put("name", book.name)
        put(
            "entries",
            buildJsonArray { book.entries.forEach { add(cardEntryOf(it)) } },
        )
    }

    private fun loreEntryOf(e: WorldBookEntry) = buildJsonObject {
        // ST 原生独立 lorebook 条目内带数字 uid（sample-book.json 实证）；
        // entryId 非数字（entries 数组面导入的产物）不落键——map 键本身已保 uid 往返
        e.entryId.toIntOrNull()?.let { put("uid", it) }
        put("comment", e.title)
        put("key", strArray(e.keys))
        put("keysecondary", strArray(e.keysecondary))
        put("content", e.content)
        // ⚠ disable 是反的（worldinfo.py：enabled = not disable）
        put("disable", !e.enabled)
        put("constant", e.constant)
        put("selective", e.selective)
        put("selectiveLogic", e.selectiveLogic)
        put("position", e.position.code)
        put("depth", e.depth)
        put("role", e.role)
        put("order", e.sortOrder)
        put("probability", e.probability)
        put("useProbability", e.useProbability)
        put("extensions", matchExtensionsOf(e))
    }

    private fun cardEntryOf(e: WorldBookEntry) = buildJsonObject {
        // 真实 ST 卡内嵌条目 id 为数字（平然提瓦特/TGv3.2 实证 id:0/1）；不可解析保持字符串。
        // ⚠ 不能用 `?.let { put } ?:` 链——put 返回旧值 null 会误触 elvis 双写（实证对拍抓出）
        val numericId = e.entryId.toIntOrNull()
        if (numericId != null) put("id", numericId) else put("id", e.entryId)
        put("comment", e.title)
        put("keys", strArray(e.keys))
        put("secondary_keys", strArray(e.keysecondary))
        put("content", e.content)
        put("enabled", e.enabled)
        put("constant", e.constant)
        put("selective", e.selective)
        put("insertion_order", e.sortOrder)
        put("position", if (e.position == WorldInfoPosition.BEFORE) "before_char" else "after_char")
        put(
            "extensions",
            buildJsonObject {
                put("selectiveLogic", e.selectiveLogic)
                put("position", e.position.code)
                put("depth", e.depth)
                put("role", e.role)
                put("probability", e.probability)
                put("useProbability", e.useProbability)
                put("case_sensitive", e.caseSensitive)
                put("match_whole_words", e.matchWholeWords)
            },
        )
    }

    /** 匹配选项：两种键面同存 extensions.*（ST originalWIDataKeyMap / convertCharacterBook 同键）。 */
    private fun matchExtensionsOf(e: WorldBookEntry) = buildJsonObject {
        put("case_sensitive", e.caseSensitive)
        put("match_whole_words", e.matchWholeWords)
    }

    private fun strArray(list: List<String>) = buildJsonArray { list.forEach { add(JsonPrimitive(it)) } }
}
