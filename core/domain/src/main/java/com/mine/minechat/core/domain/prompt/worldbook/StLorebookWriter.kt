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

// ST 世界书导出 writer：归一化 WorldBook → SillyTavern lorebook JSON，StLorebookMapper 的反方向，保证往返无损。
// 两键面：toJson/toPrettyJson 为独立 lorebook 面（entries 为对象 map）；toCardBookJson 为卡内嵌面（entries 数组，position 数字/字符串双写）。
object StLorebookWriter {

    private val prettyJson = Json { prettyPrint = true }

    // 完整独立 lorebook JSON 文本（prettyPrint）。
    fun toPrettyJson(book: WorldBook): String =
        prettyJson.encodeToString(JsonObject.serializer(), toJson(book))

    // 独立 lorebook 面 → JSON 树（全局书导出消费）。
    fun toJson(book: WorldBook): JsonObject = buildJsonObject {
        put("name", book.name)
        put(
            "entries",
            buildJsonObject { book.entries.forEach { e -> put(e.entryId, loreEntryOf(e)) } },
        )
    }

    // 卡内嵌面 → character_book JSON 树（角色卡导出消费）。
    fun toCardBookJson(book: WorldBook): JsonObject = buildJsonObject {
        put("name", book.name)
        put(
            "entries",
            buildJsonArray { book.entries.forEach { add(cardEntryOf(it)) } },
        )
    }

    private fun loreEntryOf(e: WorldBookEntry) = buildJsonObject {
        // entryId 可解析为数字才写 uid（ST 原生同款），map 键本身已保 uid 往返。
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
        // id 可解析写数字（ST 卡同款），否则保持字符串。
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

    // 匹配选项：两种键面同存 extensions.*。
    private fun matchExtensionsOf(e: WorldBookEntry) = buildJsonObject {
        put("case_sensitive", e.caseSensitive)
        put("match_whole_words", e.matchWholeWords)
    }

    private fun strArray(list: List<String>) = buildJsonArray { list.forEach { add(JsonPrimitive(it)) } }
}
