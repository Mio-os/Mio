package com.mine.minechat.core.domain.prompt.regex

import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScope
import com.mine.minechat.core.model.RegexScript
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

/**
 * Golden 单测：对照 `regex_golden.json` 逐条断言输出文本与 applied 记录逐字节一致
 * （why='正则编译失败'/'无匹配'、placement 中文名、scope 码）。
 *
 * 基线 = 混合（2026-09-16 ST-wins 重录，见该文件 _meta）：
 * - 26 例 Python 参照与活体 ST 一致 → 保留原基线（≡ST）；
 * - 10 例分歧按 ST 真值重录（每例 note = ST 行号坐标 + 探针佐证用例名）；取证 =
 *   design/功能/正则宏求值/mining/probe-regex{,2}.mjs @ 活体 ST 127.0.0.1:8000（Playwright
 *   重放 runRegexScript，双跑一致，零手推）；裁决依据 = 用户裁决「跟 ST 一致」，ST
 *   engine.js/utils.js 为最高参照。gen_regex_golden.py 已封存（重跑 = 回退 Python 失真基线）。
 * - JS 原生命名组、越界 args 怪癖、旗标白名单回退等 Python re 编不过/失真的分支不进本
 *   golden，见 [RegexEngineTest] / [RegexEngineStAlignmentTest] / [RegexEngineMacroGoldenTest]。
 */
class RegexEngineGoldenTest {

    private val golden: JsonObject = Json.parseToJsonElement(
        requireNotNull(javaClass.classLoader.getResourceAsStream("regex/regex_golden.json"))
            .readBytes().decodeToString()
    ).jsonObject

    private val engine = RegexEngine()

    /** fixture 脚本 dict（norm() 同形）→ 领域模型；id 用 name 顶替（引擎不消费 id）。 */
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
            val scripts = case["scripts"]!!.jsonArray.map { scriptOf(it.jsonObject) }
            val placements = (case["placements"] as? JsonArray)
                ?.map { RegexPlacement.fromCode(it.jsonPrimitive.int)!! }
            val onlyNames = (case["onlyNames"] as? JsonArray)?.map { it.jsonPrimitive.content }
            val result = engine.run(case["input"]!!.jsonPrimitive.content, scripts, placements, onlyNames)
            assertEquals(case["output"]!!.jsonPrimitive.content, result.text, "case=$id 输出文本")
            assertApplied(id, case["applied"]!!.jsonArray.map { it.jsonObject }, result.applied)
        }
    }

    /** applied 记录逐字段核对：成功 = name/ok/scope/placement(中文名)；失败 = name/ok/why。 */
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
