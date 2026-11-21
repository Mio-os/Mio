package com.mine.minechat.core.domain.prompt.card

import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.RegexScope
import com.mine.minechat.core.model.WorldBookEntry
import com.mine.minechat.core.model.WorldInfoPosition
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// 卡内嵌资产归一：data.character_book → 私有世界书条目、data.extensions.regex_scripts → 私有正则脚本，忠实对齐 ST worldinfo.py / regex_engine.py
object CharacterCardAssetMapper {

    // data.character_book → 导入书；无此节点返回 null
    fun bookOf(data: JsonObject, cardName: String): ImportedBook? {
        val cb = data["character_book"] as? JsonObject ?: return null
        val entries = when (val raw = cb["entries"]) {
            is JsonArray -> raw.toList()
            is JsonObject -> raw.values.toList()   // dict 形态：键不参与 uid（uid 仍取条目 id 字段）
            else -> emptyList()
        }
        val items = entries.mapIndexed { i, el ->
            normCardEntry(el as? JsonObject ?: JsonObject(emptyMap()), i)
        }
        val name = cb.str("name").ifBlank { "$cardName 的世界书" }
        return ImportedBook(name = name, entries = items)
    }

    // data.extensions.regex_scripts → SCOPED 正则
    fun scriptsOf(data: JsonObject): List<RegexScript> {
        val ext = data["extensions"] as? JsonObject ?: return emptyList()
        val arr = ext["regex_scripts"] as? JsonArray ?: return emptyList()
        return arr.mapIndexed { i, el ->
            normScript(el as? JsonObject ?: JsonObject(emptyMap()), i)
        }
    }

    // worldinfo.norm_card_entry 映射

    private fun normCardEntry(e: JsonObject, index: Int): WorldBookEntry {
        val x = e["extensions"] as? JsonObject
        return WorldBookEntry(
            entryId = e["id"]?.primitiveContent?.takeIf { it.isNotBlank() } ?: "entry-$index",
            title = truthyString(e["comment"]),
            keys = strList(e["keys"]),
            keysecondary = strList(e["secondary_keys"]),
            content = truthyString(e["content"]),
            enabled = if ("enabled" in e) truthy(e["enabled"]) else true,
            constant = truthy(e["constant"]),
            selective = truthy(e["selective"]),
            selectiveLogic = x.intOr("selectiveLogic", 0),
            position = WorldInfoPosition.fromCode(cardEntryPosition(e, x)),
            depth = x.intOr("depth", 4),
            role = x.intOr("role", 0),
            sortOrder = e.intOr("insertion_order", 100),
            probability = x.intOr("probability", 100),
            useProbability = truthy(x?.get("useProbability")),
            // 匹配选项：ST 对齐增补，读 extensions.case_sensitive / match_whole_words
            caseSensitive = truthy(x?.get("case_sensitive")),
            matchWholeWords = truthy(x?.get("match_whole_words")),
        )
    }

    // card_entry_position 复刻；返回 ST 位置码 0..7
    internal fun cardEntryPosition(e: JsonObject, x: JsonObject?): Int {
        (x?.get("position") as? JsonPrimitive)?.takeIf { it !is JsonNull && !it.isString }?.let { p ->
            p.content.toIntOrNull()?.let { return it }
            p.content.toDoubleOrNull()?.let { return it.toInt() }   // float → 截断（Python int()）
        }
        val pos = e["position"] as? JsonPrimitive
        if (pos != null && pos.isString) {
            return when (pos.content) {
                "before_char" -> 0
                else -> 1   // 'after_char' 与其它字符串都归 AFTER（STR2NUM.get(p, AFTER)）
            }
        }
        return 1   // POS['AFTER']：缺失、数字 0、null 全落这里
    }

    // regex_engine.norm(r, 'SCOPED') 映射

    private fun normScript(r: JsonObject, index: Int) = RegexScript(
        id = r["id"]?.primitiveContent?.takeIf { it.isNotBlank() } ?: "rx-$index",
        name = truthyString(r["scriptName"]).ifBlank { truthyString(r["name"]) },
        scope = RegexScope.SCOPED,
        findRegex = truthyString(r["findRegex"]),
        replaceString = truthyString(r["replaceString"]),
        trimStrings = strList(r["trimStrings"]),
        placement = (r["placement"] as? JsonArray).orEmpty().mapNotNull { el ->
            (el as? JsonPrimitive)?.content?.toIntOrNull()?.let(RegexPlacement::fromCode)
        },
        disabled = truthy(r["disabled"]),
        markdownOnly = truthy(r["markdownOnly"]),
        promptOnly = truthy(r["promptOnly"]),
        runOnEdit = truthy(r["runOnEdit"]),
        substituteRegex = truthy(r["substituteRegex"]),
        minDepth = r.intOrNullSafe("minDepth"),
        maxDepth = r.intOrNullSafe("maxDepth"),
    )

    // Python 语义助手

    // Python bool(x) 语义
    internal fun truthy(el: JsonElement?): Boolean = when (el) {
        null, is JsonNull -> false
        is JsonPrimitive -> when {
            el.isString -> el.content.isNotEmpty()
            el.content == "true" -> true
            el.content == "false" -> false
            else -> (el.content.toDoubleOrNull() ?: 1.0) != 0.0
        }
        is JsonArray -> el.isNotEmpty()
        is JsonObject -> el.isNotEmpty()
    }

    // Python `x or ''` 后取字符串视图
    internal fun truthyString(el: JsonElement?): String =
        if (truthy(el)) (el as? JsonPrimitive)?.content.orEmpty() else ""

    // 列表字段：非数组 → 空表，元素取原语 content
    private fun strList(el: JsonElement?): List<String> =
        (el as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p !is JsonNull }?.content }
            ?: emptyList()

    private fun JsonObject?.intOr(key: String, def: Int): Int {
        val p = this?.get(key) as? JsonPrimitive ?: return def
        return p.content.toIntOrNull() ?: p.content.toDoubleOrNull()?.toInt() ?: def
    }

    // 可空整数（minDepth/maxDepth）：缺失/非数字 → null（= 不限）
    private fun JsonObject.intOrNullSafe(key: String): Int? {
        val p = this[key] as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        return p.content.toIntOrNull() ?: p.content.toDoubleOrNull()?.toInt()
    }

    private val JsonElement?.primitiveContent: String?
        get() = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
}
