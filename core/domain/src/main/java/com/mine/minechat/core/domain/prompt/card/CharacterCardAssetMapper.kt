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

/**
 * 卡内嵌资产归一（阶段 G）：`data.character_book` → 私有世界书条目、
 * `data.extensions.regex_scripts` → 私有正则脚本。
 *
 * 忠实对齐（golden 断言，见 test/resources/card/gen_card_golden.py）：
 *  - worldinfo.py `collect` ①（entries 支持 list 或 dict 两形态）+ `norm_card_entry`；
 *  - worldinfo.py `card_entry_position`：extensions.position(int/float 截断) → entry.position
 *    字符串映射（'before_char'→0 'after_char'→1 其它→1）→ 缺省 AFTER；**⚠ 数字 0 ≠ 'before_char'，判 AFTER**；
 *  - regex_engine.py `collect` from_card + `norm(r, 'SCOPED')`：name = scriptName or name or ''，
 *    **runOnEdit 缺省 false**（Python `bool(r.get(...))`，与 [RegexScript] 模型默认 true 不同，显式赋值）。
 *
 * Python truthy/`or ''` 语义经 [truthy]/[truthyString] 复刻；存储类型强转（uid/id → String，
 * 缺失 → 下标兜底；非数字数值字段落缺省）为文档化客户端偏差——管线只把这些值当不透明键/整数用。
 * `enabled` 缺失→true、null→false（Python `bool(e.get('enabled', True))` 的缺失/存在分野）。
 */
object CharacterCardAssetMapper {

    /** `data.character_book` → 导入书；无此节点（或非对象）返回 null。书名纯存储展示（管线不读）。 */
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

    /** `data.extensions.regex_scripts` → SCOPED 正则（owner/preset 由落库方赋值，id 落库时重生成）。 */
    fun scriptsOf(data: JsonObject): List<RegexScript> {
        val ext = data["extensions"] as? JsonObject ?: return emptyList()
        val arr = ext["regex_scripts"] as? JsonArray ?: return emptyList()
        return arr.mapIndexed { i, el ->
            normScript(el as? JsonObject ?: JsonObject(emptyMap()), i)
        }
    }

    // ── worldinfo.norm_card_entry 忠实映射 ──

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
            // 匹配选项：ST convertCharacterBook L5533-5534 读 extensions.case_sensitive /
            // match_whole_words（null → 全局默认 false）；Python 参照无此二字段，ST 对齐增补。
            caseSensitive = truthy(x?.get("case_sensitive")),
            matchWholeWords = truthy(x?.get("match_whole_words")),
        )
    }

    /** card_entry_position 忠实复刻（含「数字 0 判 AFTER」怪癖）；返回 ST 位置码 0..7。 */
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

    // ── regex_engine.norm(r, 'SCOPED') 忠实映射 ──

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

    // ── Python 语义助手 ──

    /** Python `bool(x)`：null/JsonNull/false/0/空串/空数组/空对象 = false，其余 true。 */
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

    /** Python `x or ''` 后取字符串视图：truthy 原语 → content，其余 → ""。 */
    internal fun truthyString(el: JsonElement?): String =
        if (truthy(el)) (el as? JsonPrimitive)?.content.orEmpty() else ""

    /** 列表字段（keys/trimStrings）：非数组 → 空表；元素取原语 content（非原语丢弃）。 */
    private fun strList(el: JsonElement?): List<String> =
        (el as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p !is JsonNull }?.content }
            ?: emptyList()

    private fun JsonObject?.intOr(key: String, def: Int): Int {
        val p = this?.get(key) as? JsonPrimitive ?: return def
        return p.content.toIntOrNull() ?: p.content.toDoubleOrNull()?.toInt() ?: def
    }

    /** 可空整数（minDepth/maxDepth）：缺失/null/非数字 → null（= 不限）。 */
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
