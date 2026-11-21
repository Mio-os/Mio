package com.mine.minechat.core.domain.prompt.regex

import com.mine.minechat.core.domain.prompt.macro.MacroContext
import com.mine.minechat.core.domain.prompt.macro.TavernMacroResolver
import com.mine.minechat.core.model.RegexScript
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

// 宏求值 golden 单测：macroEval 钩子挂真实 TavernMacroResolver，对照活体 ST 探针收割的期望值
// 仅覆盖环境无关宏；钩子契约单测见 RegexEngineStAlignmentTest
class RegexEngineMacroGoldenTest {

    private val golden = Json.parseToJsonElement(
        requireNotNull(javaClass.classLoader.getResourceAsStream("regex/regex_st_macro_golden.json"))
            .readBytes().decodeToString()
    ).jsonObject

    private val engine = RegexEngine()
    private val resolver = TavernMacroResolver(MacroContext())

    @Test
    fun allMacroCasesMatchStGolden() {
        val cases = golden["cases"]!!.jsonArray.map { it.jsonObject }
        assertEquals(5, cases.size, "golden 用例数异常（重录须用户裁决，不得增删）")
        for (case in cases) {
            val id = case["id"]!!.jsonPrimitive.content
            val script = RegexScript(
                id = "s", name = "s",
                findRegex = case["find"]!!.jsonPrimitive.content,
                replaceString = case["replace"]!!.jsonPrimitive.content,
                trimStrings = case["trim"]!!.jsonArray.map { it.jsonPrimitive.content },
            )
            val result = engine.run(
                case["input"]!!.jsonPrimitive.content,
                listOf(script),
                macroEval = { resolver.apply(it) ?: it },
            )
            assertEquals(case["output"]!!.jsonPrimitive.content, result.text, "case=$id")
            assertEquals(true, result.applied.single().ok, "case=$id applied.ok")
        }
    }
}
