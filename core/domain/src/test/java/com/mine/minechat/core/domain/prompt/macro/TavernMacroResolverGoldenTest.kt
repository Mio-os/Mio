package com.mine.minechat.core.domain.prompt.macro

import com.mine.minechat.core.domain.prompt.macro.engine.MacroCoercion
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

// Golden 单测（Gate A）：对照 macro_golden.json 逐字节断言（ST 新引擎语义裁决基线，禁止重生成）；
// 固定时钟，random/roll 具体值不进 golden（性质断言见 TavernMacroResolverTest）。
class TavernMacroResolverGoldenTest {

    private val golden: JsonObject = Json.parseToJsonElement(
        requireNotNull(javaClass.classLoader.getResourceAsStream("macro/macro_golden.json"))
            .readBytes().decodeToString()
    ).jsonObject

    // 用 fixture 的上下文/固定时钟/聊天历史/outlet 组装一台全新解析器。
    private fun newResolver(): TavernMacroResolver {
        val ctx = golden["context"]!!.jsonObject
        fun str(key: String) = ctx[key]!!.jsonPrimitive.content
        val resolver = TavernMacroResolver(
            context = MacroContext(
                user = str("user"), char = str("char"), group = str("group"),
                groupNotMuted = str("groupNotMuted"), notChar = str("notChar"),
                description = str("description"), personality = str("personality"),
                scenario = str("scenario"), persona = str("persona"),
                mesExamplesRaw = str("mesExamplesRaw"), charPrompt = str("charPrompt"),
                charInstruction = str("charInstruction"), creatorNotes = str("creatorNotes"),
                charVersion = str("charVersion"), model = str("model"),
                maxPrompt = str("maxPrompt"), input = str("input"), original = str("original"),
            ),
            nowProvider = { ZonedDateTime.parse(golden["fixedNow"]!!.jsonPrimitive.content) },
        )
        resolver.feedChat(
            golden["chat"]!!.jsonArray.map { m ->
                MacroChatMessage(
                    role = m.jsonObject["role"]!!.jsonPrimitive.content,
                    content = m.jsonObject["content"]!!.jsonPrimitive.content,
                )
            }
        )
        golden["outlets"]!!.jsonObject.forEach { (k, v) ->
            resolver.outlets[k] = v.jsonPrimitive.content
        }
        return resolver
    }

    @Test
    fun isolatedCasesMatchPythonGolden() {
        val mismatches = mutableListOf<String>()
        for (case in golden["isolated"]!!.jsonArray) {
            val input = case.jsonObject["input"]!!.jsonPrimitive.content
            val expected = case.jsonObject["expected"]!!.jsonPrimitive.content
            val actual = newResolver().apply(input)
            if (actual != expected) mismatches += "input=[$input] expected=[$expected] actual=[$actual]"
        }
        assertEquals(emptyList<String>(), mismatches, "isolated 差异清单")
    }

    @Test
    fun noTrimCasesMatchPythonGolden() {
        val mismatches = mutableListOf<String>()
        for (case in golden["noTrim"]!!.jsonArray) {
            val input = case.jsonObject["input"]!!.jsonPrimitive.content
            val expected = case.jsonObject["expected"]!!.jsonPrimitive.content
            val actual = newResolver().apply(input, doTrim = false)
            if (actual != expected) mismatches += "input=[$input] expected=[$expected] actual=[$actual]"
        }
        assertEquals(emptyList<String>(), mismatches, "noTrim 差异清单")
    }

    // 序列用例共享同一实例（变量仓库跨 apply 生效），最后核对两张仓库全量。
    @Test
    fun sequenceCasesMatchPythonGolden() {
        val resolver = newResolver()
        val mismatches = mutableListOf<String>()
        for (case in golden["sequence"]!!.jsonArray) {
            val input = case.jsonObject["input"]!!.jsonPrimitive.content
            val expected = case.jsonObject["expected"]!!.jsonPrimitive.content
            val actual = resolver.apply(input)
            if (actual != expected) mismatches += "input=[$input] expected=[$expected] actual=[$actual]"
        }
        val vars = golden["varsAfterSequence"]!!.jsonObject
        collectVarDiffs(vars["local"]!!.jsonObject, resolver.snapshotVarLocal(), "local", mismatches)
        collectVarDiffs(vars["global"]!!.jsonObject, resolver.snapshotVarGlobal(), "global", mismatches)
        assertEquals(emptyList<String>(), mismatches, "sequence 差异清单")
    }

    private fun collectVarDiffs(expected: JsonObject, actual: Map<String, Any?>, label: String, out: MutableList<String>) {
        val normalized = actual.mapValues { MacroCoercion.jsStringOf(it.value) }
        if (expected.mapValues { it.value.jsonPrimitive.content } != normalized) {
            out += "$label 变量仓库 expected=${expected.mapValues { it.value.jsonPrimitive.content }} actual=$normalized"
        }
    }

    @Test
    fun unresolvedCasesMatchPythonGolden() {
        for (case in golden["unresolved"]!!.jsonArray) {
            val input = case.jsonObject["input"]!!.jsonPrimitive.content
            val expected = case.jsonObject["expected"]!!.jsonArray.map { it.jsonPrimitive.content }
            assertEquals(expected, newResolver().findUnresolved(input), "input=[$input]")
        }
    }
}