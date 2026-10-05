package com.mine.minechat.core.domain.prompt.macro.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 关系型移植：Dynamic macros 12 例（e2e :879-897, :945-984, :1014-1140, :1173-1201,
 * :1296-1366；语料 md :114-242）。第 13 例 numeric 动态宏（md :124-132）N/A —— sealed
 * [DynamicMacroValue] 值域不可表达 number/boolean，ST MacroEngine.js :199-209 自标
 * "unsupported number/boolean format"，裁决详见 [RelationalHarness] 头注。
 *
 * rawEnv 逐字段照搬 ST 原 setup（content 多为 '' 且与被求值 input 不同 —— 忠实还原；
 * env.content/contentHash 以 rawEnv.content 为准）。多求值用例（optional 双跑 /
 * case-insensitive 三跑）与 ST 同：复用同一 env 实例。
 */
class MacroEngineRelationalDynamicTest {

    @Test
    fun stringValueDynamicMacroResolves() {
        val input = "Test: {{myvalue}}"
        val output = RelationalHarness.evaluateBare(
            input,
            MacroEnvRawContext(content = input, dynamicMacros = mapOf("myvalue" to DynamicMacroStringValue("hello world"))),
        ).first
        assertEquals("Test: hello world", output)
    }

    @Test
    fun handlerFunctionDynamicMacroResolves() {
        val output = RelationalHarness.evaluateBare(
            "Result: {{dyn}}",
            MacroEnvRawContext(content = "", dynamicMacros = mapOf("dyn" to DynamicMacroHandlerValue({ "handler result" }))),
        ).first
        assertEquals("Result: handler result", output)
    }

    @Test
    fun handlerReceivesExecutionContext() {
        val output = RelationalHarness.evaluateBare(
            "{{dyn}}",
            MacroEnvRawContext(
                content = "full content here",
                dynamicMacros = mapOf("dyn" to DynamicMacroHandlerValue({ ctx -> "name=${ctx.name}, content=${ctx.env.content}" })),
            ),
        ).first
        assertEquals("name=dyn, content=full content here", output)
    }

    @Test
    fun optionsDynamicMacroResolves() {
        // ST options 里的 description 为 MacroBrowser UI 元数据，不移植（D4）
        val output = RelationalHarness.evaluateBare(
            "{{greet}}",
            MacroEnvRawContext(content = "", dynamicMacros = mapOf(
                "greet" to DynamicMacroOptionsValue(MacroDefinitionOptions(handler = { "Hello from options!" })),
            )),
        ).first
        assertEquals("Hello from options!", output)
    }

    @Test
    fun optionsSupportUnnamedArguments() {
        val output = RelationalHarness.evaluateBare(
            "{{greet::World}}",
            MacroEnvRawContext(content = "", dynamicMacros = mapOf("greet" to greetDef())),
        ).first
        assertEquals("Hello, World!", output)
    }

    @Test
    fun optionsSupportMultipleUnnamedArguments() {
        val output = RelationalHarness.evaluateBare(
            "{{wrap::hello::[::]}}",
            MacroEnvRawContext(content = "", dynamicMacros = mapOf(
                "wrap" to DynamicMacroOptionsValue(MacroDefinitionOptions(
                    unnamedArgs = UnnamedArgsDefs(listOf(
                        MacroUnnamedArgDef(name = "content"),
                        MacroUnnamedArgDef(name = "prefix"),
                        MacroUnnamedArgDef(name = "suffix"),
                    )),
                    handler = { ctx -> "${ctx.unnamedArgs[1]}${ctx.unnamedArgs[0]}${ctx.unnamedArgs[2]}" },
                )),
            )),
        ).first
        assertEquals("[hello]", output)
    }

    @Test
    fun optionsSupportOptionalArguments() {
        val env = MacroEnvBuilder.buildFromRawEnv(MacroEnvRawContext(content = "", dynamicMacros = mapOf(
            "greet" to DynamicMacroOptionsValue(MacroDefinitionOptions(
                unnamedArgs = UnnamedArgsDefs(listOf(
                    MacroUnnamedArgDef(name = "name"),
                    MacroUnnamedArgDef(name = "greeting", optional = true, defaultValue = "Hello"),
                )),
                handler = { ctx ->
                    // ST `${greeting || 'Hello'}, ${name}!`：registry 不回填 defaultValue（同 ST），
                    // 缺参 → undefined → handler 侧 || 兜 'Hello'；此处 getOrElse+ifEmpty 逐语义对应
                    val greeting = ctx.unnamedArgs.getOrElse(1) { "" }.ifEmpty { "Hello" }
                    "$greeting, ${ctx.unnamedArgs[0]}!"
                },
            )),
        )))
        val engine = MacroEngine(RelationalHarness.builtinRegistry())
        assertEquals("Hello, World!", engine.evaluate("{{greet::World}}", env))
        assertEquals("Hi, World!", engine.evaluate("{{greet::World::Hi}}", env))
    }

    @Test
    fun optionsSupportListArguments() {
        val output = RelationalHarness.evaluateBare(
            "{{join::-::a::b::c}}",
            MacroEnvRawContext(content = "", dynamicMacros = mapOf(
                "join" to DynamicMacroOptionsValue(MacroDefinitionOptions(
                    unnamedArgs = UnnamedArgsDefs(listOf(MacroUnnamedArgDef(name = "separator"))),
                    list = MacroListSpec(),
                    handler = { ctx -> ctx.list.orEmpty().joinToString(ctx.unnamedArgs[0]) },
                )),
            )),
        ).first
        assertEquals("a-b-c", output)
    }

    @Test
    fun optionsRespectStrictArgsFalse() {
        val log = CollectingMacroLog()
        val output = RelationalHarness.evaluateBare(
            "{{calc::abc}}",
            MacroEnvRawContext(content = "", dynamicMacros = mapOf("calc" to calcDef(strictArgs = false))),
            log = log,
        ).first
        assertEquals("#abc#", output)
        assertTrue(RelationalHarness.warningsContaining(log, "calc", "expected type integer").isNotEmpty())
    }

    @Test
    fun dynamicMacroOverridesRegisteredMacroOfSameName() {
        val output = RelationalHarness.evaluateBare(
            "{{user}}",
            MacroEnvRawContext(
                content = "",
                name1Override = "User",
                dynamicMacros = mapOf("user" to DynamicMacroStringValue("DynamicUser")),
            ),
        ).first
        assertEquals("DynamicUser", output)
    }

    @Test
    fun dynamicMacroNamesMatchCaseInsensitively() {
        val env = MacroEnvBuilder.buildFromRawEnv(
            MacroEnvRawContext(content = "", dynamicMacros = mapOf("MyMacro" to DynamicMacroStringValue("value"))),
        )
        val engine = MacroEngine(RelationalHarness.builtinRegistry())
        assertEquals("value", engine.evaluate("{{MyMacro}}", env))
        assertEquals("value", engine.evaluate("{{mymacro}}", env))
        assertEquals("value", engine.evaluate("{{MYMACRO}}", env))
    }

    @Test
    fun multipleDifferentDynamicMacrosInSameEvaluation() {
        val output = RelationalHarness.evaluateBare(
            "{{a}}-{{b}}-{{c}}",
            MacroEnvRawContext(content = "", dynamicMacros = mapOf(
                "a" to DynamicMacroStringValue("alpha"),
                "b" to DynamicMacroHandlerValue({ "beta" }),
                "c" to DynamicMacroOptionsValue(MacroDefinitionOptions(handler = { "gamma" })),
            )),
        ).first
        assertEquals("alpha-beta-gamma", output)
    }

    private fun greetDef() = DynamicMacroOptionsValue(MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(MacroUnnamedArgDef(name = "name"))),
        handler = { ctx -> "Hello, ${ctx.unnamedArgs[0]}!" },
    ))

    private fun calcDef(strictArgs: Boolean) = DynamicMacroOptionsValue(MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(MacroUnnamedArgDef(name = "value", type = listOf(MacroValueType.INTEGER)))),
        strictArgs = strictArgs,
        handler = { "#${it.unnamedArgs[0]}#" },
    ))
}
