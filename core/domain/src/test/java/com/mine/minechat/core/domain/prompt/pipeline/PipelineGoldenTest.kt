package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.domain.prompt.preset.StPresetMapper
import com.mine.minechat.core.domain.prompt.worldbook.MergeStrategy
import com.mine.minechat.core.domain.prompt.worldbook.MergeTieBreak
import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScope
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.core.model.WorldBookEntry
import com.mine.minechat.core.model.WorldInfoPosition
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * 阶段 F 管线 golden（9 用例，gen_pipeline_golden.py 调权威参考
 * st_pipeline/assembler.build() 全链产出期望；生成器与本文件同目录 resources/pipeline/）。
 *
 * **例外（不可用生成器重刷）**：`regex_placements` / `regex_only_names` 两用例的 expect 已按
 * **ST 真实语义**修订——正则按消息类型路由（placement [5] 不碰聊天/系统块、[1]/[2] 不碰
 * 系统块），Python 参照的「步骤 9 全消息无差别正则」为失真；实证见 st_req.txt，
 * 修订理由见 [PromptBuilder] KDoc 偏差 5 与 [PipelineRegexRouting]。
 *
 * Kotlin 侧走完整 [PromptBuilder.build]：卡校验/覆盖 → 宏 → CF → 历史 → 世界书子链
 * （[PipelineWorldInfo]）→ 预设展开 → 扩展 → 正则 → 最终宏 → 丢空 → squash → 采样，
 * 逐字节断言四件套：
 *  - messages = body['messages'] × report['messages']（role/slot/content）；
 *  - sampling = body 采样 10 键（未设即 null）；
 *  - unresolved = report['未替换宏']；
 *  - trace = report['预设']['展开轨迹']（过滤「跳过·仓库无此条」——repo-miss 顺序项
 *    在 StPresetMapper 导入期已消化，见其 KDoc 偏差）。
 *
 * 边界（生成器文件头同文）：世界书**文件加载层**的字段怪癖属阶段 G 导入边界；
 * 本 golden 两侧都从已归一的领域书（fixture books）出发，下游全链一致。
 */
class PipelineGoldenTest {

    private val cases: JsonArray = run {
        val text = javaClass.classLoader
            .getResourceAsStream("pipeline/pipeline_golden.json")!!
            .bufferedReader().use { it.readText() }
        Json.parseToJsonElement(text).jsonObject["cases"]!!.jsonArray
    }

    @Test
    fun `all cases match python golden`() {
        for (case in cases) runCase(case.jsonObject)
    }

    private fun runCase(c: JsonObject) {
        val id = c.str("id")
        val preset = (c["preset"] as? JsonObject)?.let {
            StPresetMapper.map(it, presetId = "p-$id", groupId = c.intOr("groupId", 100001))
        }
        val books = c["books"]!!.jsonArray.map { bookOf(it.jsonObject) }
        val result = PromptBuilder.build(
            card = cardOf(c["card"]!!.jsonObject),
            preset = preset,
            characterBooks = books.filter { it.first == "character" }.map { it.second },
            globalBooks = books.filter { it.first == "global" }.map { it.second },
            regexScripts = c["scripts"]!!.jsonArray.map { scriptOf(it.jsonObject) },
            history = c["hist"]!!.jsonArray.map {
                val h = it.jsonObject
                PipelineHistoryMessage(
                    h.str("role"), h.str("content"), h.boolOr("fromCard", false))
            },
            config = configOf(c["config"]!!.jsonObject),
        )

        val expect = c["expect"]!!.jsonObject
        val expectMsgs = expect["messages"]!!.jsonArray.map { it.jsonObject }
            .map { Triple(it.str("role"), it.str("slot"), it.str("content")) }
        assertEquals(expectMsgs,
            result.messages.map { Triple(it.role, it.slot, it.content) }, "$id messages")

        val s = expect["sampling"]!!.jsonObject
        val a = result.sampling
        assertEquals(s.dbl("temperature"), a.temperature, "$id temperature")
        assertEquals(s.dbl("topP"), a.topP, "$id topP")
        assertEquals(s.intN("topK"), a.topK, "$id topK")
        assertEquals(s.dbl("topA"), a.topA, "$id topA")
        assertEquals(s.dbl("minP"), a.minP, "$id minP")
        assertEquals(s.dbl("repetitionPenalty"), a.repetitionPenalty, "$id repPenalty")
        assertEquals(s.dbl("frequencyPenalty"), a.frequencyPenalty, "$id freqPenalty")
        assertEquals(s.dbl("presencePenalty"), a.presencePenalty, "$id presPenalty")
        assertEquals(s.intN("maxTokens"), a.maxTokens, "$id maxTokens")
        assertEquals(s.boolN("stream"), a.stream, "$id stream")

        assertEquals(expect["unresolved"]!!.jsonArray.map { it.jsonPrimitive.content },
            result.unresolvedMacros, "$id unresolved")

        val expectTrace = expect["trace"]!!.jsonArray.map { it.jsonObject }
            .filter { it.str("结果") != "跳过·仓库无此条" }
            .map { Triple(it.intOr("idx", -1), it.str("id"), it.str("结果")) }
        assertEquals(expectTrace,
            result.trace.map { Triple(it.idx, it.identifier, it.result) }, "$id trace")
    }

    // ── fixture 解码（形状 = 生成器输出，键名与领域模型对齐） ──

    private fun bookOf(b: JsonObject): Pair<String, WorldBook> {
        val entries = b["entries"]!!.jsonArray.map { f ->
            val fx = f.jsonObject
            WorldBookEntry(
                entryId = fx.str("uid"), title = fx.strOr("title") ?: "",
                keys = fx.strList("keys"), keysecondary = fx.strList("keysecondary"),
                content = fx.strOr("content") ?: "",
                enabled = fx.boolOr("enabled", true),
                constant = fx.boolOr("constant", false),
                selective = fx.boolOr("selective", false),
                selectiveLogic = fx.intOr("selectiveLogic", 0),
                position = WorldInfoPosition.fromCode(fx.intOr("position", 1)),
                depth = fx.intOr("depth", 4), role = fx.intOr("role", 0),
                sortOrder = fx.intOr("sortOrder", 100),
                probability = fx.intOr("probability", 100),
                useProbability = fx.boolOr("useProbability", false))
        }
        val source = b.str("source")
        return source to WorldBook(
            id = b.str("id"), name = b.str("id"),
            enabled = b.boolOr("bookEnabled", true), entries = entries)
    }

    private fun scriptOf(s: JsonObject) = RegexScript(
        id = s.str("id"), name = s.str("name"),
        scope = RegexScope.fromCode(s.intOr("scope", 0)),
        findRegex = s.str("find"), replaceString = s.strOr("replace") ?: "",
        trimStrings = s.strList("trim"),
        placement = s.intList("placement").mapNotNull { RegexPlacement.fromCode(it) },
        disabled = s.boolOr("disabled", false))

    private fun cardOf(k: JsonObject) = PipelineCard(
        name = k.strOr("name") ?: "", description = k.strOr("description") ?: "",
        personality = k.strOr("personality") ?: "", scenario = k.strOr("scenario") ?: "",
        firstMes = k.strOr("firstMes") ?: "", mesExample = k.strOr("mesExample") ?: "",
        systemPrompt = k.strOr("systemPrompt") ?: "",
        postHistoryInstructions = k.strOr("postHistoryInstructions") ?: "",
        creatorNotes = k.strOr("creatorNotes") ?: "",
        characterVersion = k.strOr("characterVersion") ?: "")

    private fun configOf(k: JsonObject) = PipelineConfig(
        cardRequire = k.strList("cardRequire"),
        cardOverride = k.strMap("cardOverride"),
        presetEnabled = k.boolOr("presetEnabled", true),
        presetOnlyEnabled = k.boolOr("presetOnlyEnabled", true),
        usePresetSampling = k.boolOr("usePresetSampling", true),
        wiStrategy = MergeStrategy.fromStName(k.strOr("wiStrategy")),
        wiAscending = k.boolOr("wiAscending", true),
        wiTieBreak = MergeTieBreak.fromStName(k.strOr("wiTieBreak")),
        wiPositionOverrides = (k["wiPositionOverrides"]!!.jsonObject)
            .mapValues { WorldInfoPosition.fromCode(it.value.jsonPrimitive.content.toInt()) },
        wiOnlyEnabled = k.boolOr("wiOnlyEnabled", true),
        wiDoActivation = k.boolOr("wiDoActivation", true),
        wiRecursionRounds = k.intOr("wiRecursionRounds", 10),
        wiInjectDepth = k.boolOr("wiInjectDepth", true),
        regexExecute = k.boolOr("regexExecute", false),
        regexPlacements = k.intList("regexPlacements")
            .mapNotNull { RegexPlacement.fromCode(it) },
        regexOnlyNames = k.strList("regexOnlyNames"),
        userName = k.strOr("userName") ?: "User",
        model = k.strOr("model") ?: "",
        historyWrap = k.strMap("historyWrap"),
        extensionPrompts = k.strMap("extensionPrompts"),
        manualTemperature = k.dbl("manualTemperature"),
        manualMaxTokens = k.intN("manualMaxTokens"),
        manualStream = k.boolN("manualStream"),
        squashSystem = k.boolN("squashSystem"),
        dropEmpty = k.boolOr("dropEmpty", true))

    // ── JSON 助手 ──

    private fun JsonObject.str(key: String) = this[key]!!.jsonPrimitive.content
    private fun JsonObject.strOr(key: String) =
        (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.boolOr(key: String, def: Boolean) =
        (this[key] as? JsonPrimitive)?.booleanOrNull ?: def
    private fun JsonObject.boolN(key: String) =
        (this[key] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.intOr(key: String, def: Int) =
        (this[key] as? JsonPrimitive)?.intOrNull ?: def
    private fun JsonObject.intN(key: String) = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.dbl(key: String) = (this[key] as? JsonPrimitive)?.doubleOrNull
    private fun JsonObject.strList(key: String) =
        (this[key] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    private fun JsonObject.intList(key: String) =
        (this[key] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.intOrNull }
    private fun JsonObject.strMap(key: String) =
        (this[key] as? JsonObject)?.mapValues { it.value.jsonPrimitive.content }
            ?: emptyMap()
}
