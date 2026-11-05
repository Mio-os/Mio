package com.mine.minechat.core.domain.prompt.macro.engine

import com.mine.minechat.core.domain.prompt.macro.engine.definitions.registerBuiltinMacros
import java.time.Instant
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

// ST 官方 e2e 收割 golden（全量 30 套件 276 例）逐字节对拍全部内建定义 + 新语法消费面（{{if}}/scoped/惰性参数/变量简写）。
// 每例固定种子 registerBuiltinMacros(registry, Random(42))；harness 复刻 ST e2e 三种 rawEnv 形态，warnings 按 message 前缀对拍。
class MacroEngineGoldenTest {

    private fun resource(name: String): String =
        requireNotNull(javaClass.classLoader.getResourceAsStream("macro-engine/$name")) { name }
            .readBytes().decodeToString()

    private val golden = Json.parseToJsonElement(resource("macro_engine_golden.json")).jsonArray

    @Test
    fun engineGoldenGate276Cases() {
        val selected = golden.map { it.jsonObject }.filter { case ->
            case.getValue("suite").jsonPrimitive.content in GATE_SUITES
        }
        assertEquals(276, selected.size, "阶段 5 Gate E2 用例数（30 套件全量）")

        for (case in selected) {
            val suite = case.getValue("suite").jsonPrimitive.content
            val name = case.getValue("name").jsonPrimitive.content
            val input = case.getValue("input").jsonPrimitive.content
            val label = "$suite > $name input=[$input]"

            val registry = MacroRegistry()
            registerBuiltinMacros(registry, Random(42))
            val log = CollectingMacroLog()
            val env = MacroEnvBuilder.buildFromRawEnv(buildRawEnv(case, suite, name, input, registry))
            val actual = MacroEngine(registry).evaluate(input, env, log = log)

            assertEquals(case.getValue("expected").jsonPrimitive.content, actual, label)

            val goldenWarnings = case["warnings"]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList()
            val actualWarnings = log.warnings.map { "${it.kind.stPrefix} ${it.message}" }
            assertEquals(goldenWarnings.size, actualWarnings.size, "$label warnings 条数 golden=$goldenWarnings actual=$actualWarnings")
            val unmatched = goldenWarnings.toMutableList()
            for (console in actualWarnings) {
                val idx = unmatched.indexOfFirst { it == console || (it.startsWith(console) && it[console.length] == ' ') }
                assertTrue(idx >= 0, "$label warning 与 golden 不匹配\n actual=[$console]\n golden=$unmatched")
                unmatched.removeAt(idx)
            }
        }
    }

    // 按套件/用例名分派三种 ST harness rawEnv 形态（标准/Environment/Dynamic）。
    private fun buildRawEnv(
        case: JsonObject,
        suite: String,
        name: String,
        input: String,
        registry: MacroRegistry,
    ): MacroEnvRawContext {
        if (suite == ENV_SUITE) {
            registry.registerMacro("env-content", MacroDefinitionOptions(handler = { it.env.content }))
            return MacroEnvRawContext(content = ENV_CONTENT)
        }
        DYNAMIC_SETUPS[name]?.let { return MacroEnvRawContext(content = input, dynamicMacros = it) }
        val local = MapVariableStore()
        val global = MapVariableStore()
        case["vars"]?.jsonObject?.get("local")?.jsonObject?.forEach { (k, v) -> local.set(k, v.jsonPrimitive.content) }
        case["vars"]?.jsonObject?.get("global")?.jsonObject?.forEach { (k, v) -> global.set(k, v.jsonPrimitive.content) }
        return MacroEnvRawContext(
            content = input,
            name1Override = "User",
            name2Override = "Character",
            variables = MacroVariableStores(local, global),
            nowMillis = PINNED_NOW_MILLIS,
        )
    }

    private companion object {
        const val ENV_SUITE = "MacroEngine > Environment"
        const val ENV_CONTENT = "This is the full original input string."

        // Gate E2 = 全部 30 套件（旧语法 18 套件 + 新语法 12 套件）。
        val GATE_SUITES = setOf(
            "MacroEngine > Basic evaluation",
            "MacroEngine > Unnamed arguments",
            "MacroEngine > Nested macros",
            "MacroEngine > Unknown macros",
            "MacroEngine > Comment macro",
            "MacroEngine > Trim macro",
            "MacroEngine > Legacy compatibility",
            "MacroEngine > Bracket handling around macros",
            "MacroEngine > Arity errors",
            ENV_SUITE,
            "MacroEngine > Dynamic macros > String value dynamic macros",
            "MacroEngine > Dynamic macros > Handler function dynamic macros",
            "MacroEngine > Dynamic macros > MacroDefinitionOptions dynamic macros",
            "MacroEngine > Macro flags",
            "MacroEngine > Variable Shorthand Syntax",
            "MacroEngine > Variable Shorthand Lazy Evaluation",
            "MacroEngine > Variable Shorthand Edge Cases",
            "MacroEngine > Variable Macros (hasvar, deletevar)",
            // ---- 阶段 5 归队 12 套件（新语法：{{if}} 七件 / 延迟参数 / scoped 三件 / in-{{if}} 简写）----
            "MacroEngine > {{if}} conditional macro > with literal values",
            "MacroEngine > {{if}} conditional macro > with macro name resolution",
            "MacroEngine > {{if}} conditional macro > with nested macros in condition",
            "MacroEngine > {{if}} conditional macro > with space-separated condition",
            "MacroEngine > {{if}} conditional macro > with inverted condition (!)",
            "MacroEngine > {{if}} conditional macro > with {{else}} branch",
            "MacroEngine > {{if}} conditional macro > scoped usage",
            "MacroEngine > Delayed Argument Resolution ({{if}} branch isolation)",
            "MacroEngine > scoped content auto-trim",
            "MacroEngine > Scoped macros",
            "MacroEngine > Scoped macros > scoped macros nested inside arguments",
            "MacroEngine > Variable Shorthand in {{if}} Macro",
        )

        // 收割时钟锚点（time_UTC±N 的 golden 期望值由此而来）。
        val PINNED_NOW_MILLIS = Instant.parse("2026-09-14T15:00:00Z").toEpochMilli()

        // ST e2e Dynamic macros 三套件 6 例的原 setup（键 = case name）。
        val DYNAMIC_SETUPS: Map<String, Map<String, DynamicMacroValue>> = mapOf(
            "should not resolve string dynamic macro when called with arguments" to
                mapOf("myvalue" to DynamicMacroStringValue("hello")),
            "should not resolve handler dynamic macro when called with arguments due to strict arity" to
                mapOf("dyn" to DynamicMacroHandlerValue({ "OK" })),
            "should enforce type validation in dynamic macro with options" to
                mapOf(
                    "calc" to DynamicMacroOptionsValue(
                        MacroDefinitionOptions(
                            unnamedArgs = UnnamedArgsDefs(listOf(MacroUnnamedArgDef(name = "value", type = listOf(MacroValueType.INTEGER)))),
                            strictArgs = true,
                            handler = { "#${it.unnamedArgs[0]}#" },
                        ),
                    ),
                ),
            "should fail arity check in dynamic macro with options when too few args" to
                mapOf("greet" to greetMacro()),
            "should fail arity check in dynamic macro with options when too many args" to
                mapOf("greet" to greetMacro()),
            "should handle invalid MacroDefinitionOptions gracefully" to
                mapOf("bad" to DynamicMacroOptionsValue(MacroDefinitionOptions(unnamedArgs = UnnamedArgsCount(1)))),
        )

        private fun greetMacro() = DynamicMacroOptionsValue(
            MacroDefinitionOptions(
                unnamedArgs = UnnamedArgsDefs(listOf(MacroUnnamedArgDef(name = "name"))),
                handler = { "Hello, ${it.unnamedArgs[0]}!" },
            ),
        )
    }
}
