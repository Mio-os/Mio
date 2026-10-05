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

/**
 * 宏求值 golden 单测 —— ST engine.js:444（替换串拼装产物整体过 substituteParams）+
 * :460（trimStrings 每条目先过 substituteParams）：macroEval 钩子挂**真实**
 * [TavernMacroResolver]（[MacroContext] 全默认、无聊天上下文），期望值 =
 * `regex_st_macro_golden.json`（活体 ST 探针收割，零手推；仅环境无关宏——
 * {{char}}/{{user}} 等上下文依赖宏由管线接线测试覆盖）。
 * 钩子契约（每 match 调用 / null=字面）单测见 [RegexEngineStAlignmentTest]。
 */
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
