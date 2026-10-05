package com.mine.minechat.core.domain.prompt.macro.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * buildMacroDefFromOptions 单测（ST `MacroRegistry.js` :484-680）：语义校验 message 逐字节 +
 * 归一化形态（trim / 缺省值 / optional 后缀 / count 展开 / list 校验）。
 * 注册面集成（RegisterError 包装、别名条目）见 MacroRegistryTest。
 */
class MacroDefinitionBuildTest {

    private fun options(
        unnamedArgs: UnnamedArgsSpec? = null,
        list: MacroListSpec? = null,
        aliases: List<MacroAlias>? = null,
        handler: MacroHandler = { "" },
    ) = MacroDefinitionOptions(aliases = aliases, unnamedArgs = unnamedArgs, list = list, handler = handler)

    @Test
    fun buildTrimsNameAndAppliesDefaults() {
        val def = buildMacroDefFromOptions("  my-macro ", options())
        assertEquals("my-macro", def.name)
        assertEquals(0, def.minArgs)
        assertEquals(0, def.maxArgs)
        assertTrue(def.strictArgs) // ST :598 缺省 true
        assertFalse(def.delayArgResolution) // ST :651 缺省 false
        assertEquals(emptyList(), def.aliases)
        assertNull(def.list)
    }

    @Test
    fun buildRejectsInvalidName() {
        val e = assertFailsWith<IllegalArgumentException> { buildMacroDefFromOptions("1abc", options()) }
        assertEquals("Macro name \"1abc\" is invalid. Must start with a letter, followed by alphanumeric characters or hyphens.", e.message)
    }

    @Test
    fun buildRejectsMissingHandler() {
        val e = assertFailsWith<IllegalArgumentException> { buildMacroDefFromOptions("x", MacroDefinitionOptions()) }
        assertEquals("Macro \"x\" options.handler must be a function.", e.message)
    }

    @Test
    fun buildRejectsBadAliases() {
        val empty = assertFailsWith<IllegalArgumentException> { buildMacroDefFromOptions("x", options(aliases = listOf(MacroAlias("  ")))) }
        assertEquals("Macro \"x\" options.aliases[0].alias must be a non-empty string.", empty.message)
        val invalid = assertFailsWith<IllegalArgumentException> { buildMacroDefFromOptions("x", options(aliases = listOf(MacroAlias("1a")))) }
        assertEquals("Macro \"x\" options.aliases[0].alias \"1a\" is invalid. Must start with a letter, followed by word chars or hyphens.", invalid.message)
        val same = assertFailsWith<IllegalArgumentException> { buildMacroDefFromOptions("x", options(aliases = listOf(MacroAlias("X")))) }
        assertEquals("Macro \"x\" options.aliases[0].alias cannot be the same as the macro name (insensitive).", same.message)
        val ok = buildMacroDefFromOptions("x", options(aliases = listOf(MacroAlias(" Al ", visible = false))))
        assertEquals(listOf(MacroAlias("Al", visible = false)), ok.aliases) // trim 后入表，visible 显式 false 保留
    }

    @Test
    fun buildNormalizesUnnamedArgDefs() {
        val def = buildMacroDefFromOptions("x", options(unnamedArgs = UnnamedArgsDefs(listOf(
            MacroUnnamedArgDef(name = " a ", defaultValue = " d ", type = emptyList()),
            MacroUnnamedArgDef(name = "b", optional = true),
        ))))
        assertEquals(1, def.minArgs) // ST :564 firstOptional 下标
        assertEquals(2, def.maxArgs)
        assertEquals(MacroUnnamedArgDef("a", optional = false, defaultValue = "d", type = listOf(MacroValueType.STRING)), def.unnamedArgDefs[0])
        assertTrue(def.unnamedArgDefs[1].optional)
    }

    @Test
    fun buildRejectsBadArgDefs() {
        val emptyName = assertFailsWith<IllegalArgumentException> {
            buildMacroDefFromOptions("x", options(unnamedArgs = UnnamedArgsDefs(listOf(MacroUnnamedArgDef("  ")))))
        }
        assertEquals("Macro \"x\" options.unnamedArgs[0].name must be a non-empty string when using argument definitions.", emptyName.message)
        val order = assertFailsWith<IllegalArgumentException> {
            buildMacroDefFromOptions("x", options(unnamedArgs = UnnamedArgsDefs(listOf(
                MacroUnnamedArgDef("a", optional = true), MacroUnnamedArgDef("b"),
            ))))
        }
        assertEquals("Macro \"x\" options.unnamedArgs[1] is required but follows an optional argument. Optional args must be a suffix.", order.message)
        val neg = assertFailsWith<IllegalArgumentException> { buildMacroDefFromOptions("x", options(unnamedArgs = UnnamedArgsCount(-1))) }
        assertEquals("Macro \"x\" options.unnamedArgs must be a non-negative integer when provided.", neg.message)
    }

    @Test
    fun buildExpandsArgCount() {
        val def = buildMacroDefFromOptions("x", options(unnamedArgs = UnnamedArgsCount(2)))
        assertEquals(2, def.minArgs)
        assertEquals(2, def.maxArgs)
        assertEquals(listOf("arg1", "arg2"), def.unnamedArgDefs.map { it.name }) // ST :572-577 泛型定义
    }

    @Test
    fun buildRejectsBadListSpec() {
        val min = assertFailsWith<IllegalArgumentException> { buildMacroDefFromOptions("x", options(list = MacroListSpec(min = -1))) }
        assertEquals("Macro \"x\" options.list.min must be a non-negative integer when provided.", min.message)
        val max = assertFailsWith<IllegalArgumentException> { buildMacroDefFromOptions("x", options(list = MacroListSpec(min = 2, max = 1))) }
        assertEquals("Macro \"x\" options.list.max must be greater than or equal to options.list.min.", max.message)
    }
}
