package com.mine.mio.core.domain.prompt.regex

import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.RegexScope
import com.mine.mio.core.model.RegexScript
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Golden 单测：对照 regex_golden.json 逐条断言输出文本与 applied 记录一致
// 基线 = Python 参照 + 活体 ST 探针重录；不进 golden 的分支见 StAlignmentTest 等
class RegexEngineGoldenTest {

    private val golden: JsonObject = Json.parseToJsonElement(
        requireNotNull(javaClass.classLoader.getResourceAsStream("regex/regex_golden.json"))
            .readBytes().decodeToString()
    ).jsonObject

    private val engine = RegexEngine()

    // fixture 脚本 dict → 领域模型（id 用 name 顶替）
    private fun scriptOf(o: JsonObject) = RegexScript(
        id = o["name"]!!.jsonPrimitive.content,
        name = o["name"]!!.jsonPrimitive.content,
        scope = RegexScope.fromCode(o["scope"]!!.jsonPrimitive.int),
        findRegex = o["find"]!!.jsonPrimitive.content,
        replaceString = o["replace"]!!.jsonPrimitive.content,
        trimStrings = o["trim"]!!.jsonArray.map { it.jsonPrimitive.content },
        placement = o["placement"]!!.jsonArray.mapNotNull { RegexPlacement.fromCode(it.jsonPrimitive.int) },
        disabled = o["disabled"]!!.jsonPrimitive.boolean,
    )

    @Test
    fun allCasesMatchGolden() {
        val cases = golden["cases"]!!.jsonArray.map { it.jsonObject }
        assertTrue(cases.size >= 30, "golden 用例数异常: ${cases.size}")
        for (case in cases) {
            val id = case["id"]!!.jsonPrimitive.content
            val rawScripts = case["scripts"]!!.jsonArray.map { it.jsonObject }
            val rawPlacements = (case["placements"] as? JsonArray)?.map { it.jsonPrimitive.int }
            val usesRetired = rawPlacements.orEmpty().any { RegexPlacement.fromCode(it) == null } ||
                rawScripts.any { s ->
                    s["scope"]!!.jsonPrimitive.int == 2 ||
                        s["placement"]!!.jsonArray.any { RegexPlacement.fromCode(it.jsonPrimitive.int) == null }
                }
            if (usesRetired) continue
            val scripts = rawScripts.map { scriptOf(it) }
            val placements = rawPlacements?.mapNotNull { RegexPlacement.fromCode(it) }
            val onlyNames = (case["onlyNames"] as? JsonArray)?.map { it.jsonPrimitive.content }
            val result = engine.run(case["input"]!!.jsonPrimitive.content, scripts, placements, onlyNames)
            assertEquals(case["output"]!!.jsonPrimitive.content, result.text, "case=$id 输出文本")
            assertApplied(id, case["applied"]!!.jsonArray.map { it.jsonObject }, result.applied)
        }
    }

    // applied 记录逐字段核对：成功 = name/ok/scope/placement；失败 = name/ok/why
    private fun assertApplied(id: String, expected: List<JsonObject>, actual: List<RegexApplied>) {
        assertEquals(expected.size, actual.size, "case=$id applied 条数")
        expected.zip(actual).forEach { (e, a) ->
            assertEquals(e["name"]!!.jsonPrimitive.content, a.name, "case=$id applied.name")
            assertEquals(e["ok"]!!.jsonPrimitive.boolean, a.ok, "case=$id applied.ok")
            if (e.containsKey("why")) {
                assertEquals(e["why"]!!.jsonPrimitive.content, a.why, "case=$id applied.why")
                assertNull(a.scope, "case=$id 失败记录不应带 scope")
                assertTrue(a.placements.isEmpty(), "case=$id 失败记录不应带 placement")
            } else {
                assertNull(a.why, "case=$id 成功记录不应带 why")
                assertEquals(e["scope"]!!.jsonPrimitive.int, a.scope?.code, "case=$id applied.scope")
                assertEquals(
                    e["placement"]!!.jsonArray.map { it.jsonPrimitive.content },
                    a.placements, "case=$id applied.placement",
                )
            }
        }
    }
}