package com.mine.minechat.core.domain.prompt.macro.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * 注册表单测（方案 §6 阶段 3）：覆盖 golden harness 打不到的注册面/执行面分支。
 * 所有 message 断言逐字节对照 ST `MacroRegistry.js`（别名 :236-284 / 注销 :327-331 /
 * 执行 :396-462 / 类型 :736-760）；buildMacroDefFromOptions 校验面见 MacroDefinitionBuildTest。
 */
class MacroRegistryTest {

    private val env = MacroEnvBuilder.buildFromRawEnv(MacroEnvRawContext(content = ""))

    private fun options(
        unnamedArgs: UnnamedArgsSpec? = null,
        list: MacroListSpec? = null,
        strictArgs: Boolean = true,
        aliases: List<MacroAlias>? = null,
        handler: MacroHandler = { "" },
    ) = MacroDefinitionOptions(aliases = aliases, unnamedArgs = unnamedArgs, list = list, strictArgs = strictArgs, handler = handler)

    /** 直构 [MacroInvocation] 走 executeMacro（引擎仅 resolve 闭包消费，handler 不触发时任意实例可）。 */
    private fun execute(
        registry: MacroRegistry,
        name: String,
        args: List<String> = emptyList(),
        log: MacroLog = SilentMacroLog,
        defOverride: MacroDefinition? = null,
    ): String = registry.executeMacro(
        MacroInvocation(
            name = name, args = args, rawArgs = args,
            rawInner = (listOf(name) + args).joinToString("::"),
            rawWithBraces = "{{" + (listOf(name) + args).joinToString("::") + "}}",
            flags = MacroFlags(), env = env, range = 0..0, globalOffset = 0,
        ),
        MacroEngine(registry), log, defOverride,
    )

    // ---- 注册 / 查找 / 别名 / 注销 ----

    @Test
    fun registerLookupIsTrimmedAndCaseInsensitive() {
        val registry = MacroRegistry()
        val def = registry.registerMacro("  MyMacro ", options())
        assertNotNull(def)
        assertTrue(registry.hasMacro("mymacro"))
        assertTrue(registry.hasMacro("  MYMACRO  "))
        assertSame(def, registry.getMacro("MyMacro"))
        assertEquals("my-macro", registry.registerMacro("my-macro", options())?.name)
        assertFalse(registry.hasMacro(""))
        assertFalse(registry.hasMacro("   "))
        assertNull(registry.getMacro("   "))
        assertNull(registry.getPrimaryMacro("missing"))
    }

    @Test
    fun registerFailureLogsRegisterErrorAndMacroUnavailable() {
        val registry = MacroRegistry()
        val log = CollectingMacroLog()
        assertNull(registry.registerMacro("1abc", options(), log))
        assertFalse(registry.hasMacro("1abc"))
        assertEquals(1, log.entries.size)
        assertEquals(MacroLogKind.RegisterError, log.entries[0].kind)
        assertEquals("Failed to register macro \"1abc\". The macro will not be available.", log.entries[0].message)
        assertEquals(emptyList(), log.warnings) // RegisterError 非 Warning 前缀
    }

    @Test
    fun aliasEntriesPointAtPrimary() {
        val registry = MacroRegistry()
        registry.registerMacro("main", options(aliases = listOf(MacroAlias("Al", visible = false)), handler = { "M" }))
        val alias = registry.getMacro("al")
        assertNotNull(alias)
        assertEquals("Al", alias.name) // 别名条目保留别名原样大小写（ST #registerMacroEntry copy）
        assertEquals("main", alias.aliasOf)
        assertEquals(false, alias.aliasVisible)
        assertEquals("main", registry.getPrimaryMacro("al")?.name)
        assertEquals("M", execute(registry, "al")) // 别名可执行
    }

    @Test
    fun duplicateRegistrationWarnsAndOverwrites() {
        val registry = MacroRegistry()
        val log = CollectingMacroLog()
        registry.registerMacro("dup", options(handler = { "first" }))
        registry.registerMacro("dup", options(handler = { "second" }), log)
        assertEquals(listOf(MacroLogKind.RegisterWarning), log.entries.map { it.kind })
        assertEquals("Macro \"dup\" is already registered and will be overwritten.", log.entries[0].message)
        assertEquals("second", execute(registry, "dup"))
    }

    @Test
    fun aliasOverwriteUsesAliasWording() {
        val registry = MacroRegistry()
        val log = CollectingMacroLog()
        registry.registerMacro("m1", options(aliases = listOf(MacroAlias("shared"))))
        registry.registerMacro("m2", options(aliases = listOf(MacroAlias("shared"))), log)
        assertEquals("Alias \"shared\" for macro \"m2\" overwrites an existing macro.", log.warnings.single().message)
        assertEquals("m2", registry.getMacro("shared")?.aliasOf)
    }

    @Test
    fun registerMacroAliasHappyAndFailures() {
        val registry = MacroRegistry()
        registry.registerMacro("target", options(handler = { "T" }))
        assertTrue(registry.registerMacroAlias("target", " ta ")) // 双侧 trim
        assertEquals("T", execute(registry, "ta"))
        assertEquals("target", registry.getPrimaryMacro("ta")?.name)

        val log = CollectingMacroLog()
        assertFalse(registry.registerMacroAlias("target", "1bad", log = log))
        assertFalse(registry.registerMacroAlias("target", "TARGET", log = log))
        assertFalse(registry.registerMacroAlias("missing", "okname", log = log))
        assertEquals(3, log.entries.size)
        assertTrue(log.entries.all { it.kind == MacroLogKind.RegisterError })
        assertEquals("Failed to register alias \"1bad\" for macro \"target\". The alias will not be available.", log.entries[0].message)
        assertEquals("Failed to register alias \"TARGET\" for macro \"target\". The alias will not be available.", log.entries[1].message)
        assertEquals("Failed to register alias \"okname\" for macro \"missing\". The alias will not be available.", log.entries[2].message)
    }

    @Test
    fun unregisterDoesNotCascadeToAliases() {
        val registry = MacroRegistry()
        registry.registerMacro("main", options(aliases = listOf(MacroAlias("a1"))))
        assertTrue(registry.unregisterMacro("main"))
        assertFalse(registry.unregisterMacro("main"))
        assertFalse(registry.unregisterMacro("never-registered"))
        assertTrue(registry.hasMacro("a1")) // ST unregisterMacro :327-331 不级联删别名
        assertNull(registry.getPrimaryMacro("a1")) // 主定义已不可解析
        // ST :264-267 —— 悬挂别名再挂新别名 → Could not resolve primary（RegisterError 包装）
        val log = CollectingMacroLog()
        assertFalse(registry.registerMacroAlias("a1", "a2", log = log))
        assertEquals(MacroLogKind.RegisterError, log.entries.single().kind)
        assertFalse(registry.hasMacro("a2"))
        val empty = assertFailsWith<IllegalArgumentException> { registry.unregisterMacro("  ") }
        assertEquals("Macro name must be a non-empty string", empty.message)
    }

    // ---- executeMacro：arity / 类型 / list / 上下文 / 归一 ----

    @Test
    fun executeUnregisteredThrows() {
        val e = assertFailsWith<IllegalStateException> { execute(MacroRegistry(), "nope") }
        assertEquals("Macro \"nope\" is not registered", e.message) // ST :401 用 call.name
    }

    @Test
    fun arityStrictThrowsRuntimeError() {
        val registry = MacroRegistry()
        registry.registerMacro("one", options(unnamedArgs = UnnamedArgsCount(1), handler = { it.unnamedArgs[0] }))
        val few = assertFailsWith<MacroRuntimeError> { execute(registry, "one") }
        assertEquals("Macro \"one\" called with 0 unnamed arguments but expects 1.", few.message) // ST :417 用 def.name
        val many = assertFailsWith<MacroRuntimeError> { execute(registry, "one", listOf("a", "b")) }
        assertEquals("Macro \"one\" called with 2 unnamed arguments but expects 1.", many.message)
    }

    @Test
    fun arityNonStrictWarnsButExecutes() {
        val registry = MacroRegistry()
        registry.registerMacro("lenient", options(unnamedArgs = UnnamedArgsCount(1), strictArgs = false, handler = { it.args.joinToString("+") }))
        val log = CollectingMacroLog()
        assertEquals("a+b", execute(registry, "lenient", listOf("a", "b"), log))
        assertEquals(listOf(MacroLogKind.RuntimeWarning), log.warnings.map { it.kind })
        assertEquals("Macro \"lenient\" called with 2 unnamed arguments but expects 1.", log.warnings[0].message)
    }

    @Test
    fun arityExpectationWordingWithList() {
        val registry = MacroRegistry()
        registry.registerMacro("atl", options(unnamedArgs = UnnamedArgsCount(1), list = MacroListSpec(min = 1), handler = { "" }))
        val e = assertFailsWith<MacroRuntimeError> { execute(registry, "atl", listOf("a")) }
        assertEquals("Macro \"atl\" called with 1 unnamed arguments but expects at least 2.", e.message)
        registry.registerMacro("btw", options(unnamedArgs = UnnamedArgsCount(1), list = MacroListSpec(min = 0, max = 1), handler = { "" }))
        val e2 = assertFailsWith<MacroRuntimeError> { execute(registry, "btw", listOf("a", "b", "c")) }
        assertEquals("Macro \"btw\" called with 3 unnamed arguments but expects between 1 and 2.", e2.message)
    }

    @Test
    fun listSplitAndContextSurface() {
        val registry = MacroRegistry()
        var captured: MacroExecutionContext? = null
        registry.registerMacro("split", options(unnamedArgs = UnnamedArgsCount(1), list = MacroListSpec(min = 0), handler = { ctx ->
            captured = ctx
            "ok"
        }))
        assertEquals("ok", execute(registry, "split", listOf("a", "b", "c")))
        val ctx = assertNotNull(captured)
        assertEquals("split", ctx.name) // ST :438 name = def.name
        assertEquals(listOf("a", "b", "c"), ctx.args)
        assertEquals(listOf("a"), ctx.unnamedArgs)
        assertEquals(listOf("b", "c"), ctx.list) // ST :426 超出 maxArgs 的尾巴
        assertNull(ctx.namedArgs) // ST :433 命名参数未实现，恒 null
        assertEquals(listOf("a", "b", "c"), ctx.rawArgs)
        assertEquals("split::a::b::c", ctx.raw)
        assertEquals("{{split::a::b::c}}", ctx.rawOriginal)
        assertFalse(ctx.isScoped)
        assertEquals(0..0, ctx.range)
        assertEquals(0, ctx.globalOffset)
    }

    @Test
    fun aliasExecutionUsesAliasEntryName() {
        val registry = MacroRegistry()
        registry.registerMacro("main", options(aliases = listOf(MacroAlias("al")), handler = { it.name }))
        assertEquals("al", execute(registry, "al")) // def = 别名条目（name=别名），同 ST getMacro 语义
        assertEquals("main", execute(registry, "main"))
    }

    @Test
    fun typeValidationStrictThrowsWithWording() {
        val registry = MacroRegistry()
        registry.registerMacro("typed", options(
            unnamedArgs = UnnamedArgsDefs(listOf(
                MacroUnnamedArgDef("flag", type = listOf(MacroValueType.BOOLEAN)),
                MacroUnnamedArgDef("num", optional = true, type = listOf(MacroValueType.INTEGER, MacroValueType.NUMBER)),
            )),
            handler = { "ok" },
        ))
        val e = assertFailsWith<MacroRuntimeError> { execute(registry, "typed", listOf("maybe")) }
        assertEquals("Macro \"typed\" (position 1) argument \"flag\" expected type boolean but got value \"maybe\".", e.message)
        val e2 = assertFailsWith<MacroRuntimeError> { execute(registry, "typed", listOf("on", "abc")) }
        assertEquals("Macro \"typed\" (position 2 (optional)) argument \"num\" expected type integer,number but got value \"abc\".", e2.message)
        assertEquals("ok", execute(registry, "typed", listOf(" OFF ", "-3.5"))) // 判定对 trim 后的值；多类型任一命中即过
    }

    @Test
    fun typeValidationNonStrictWarnsButExecutes() {
        val registry = MacroRegistry()
        registry.registerMacro("soft", options(
            unnamedArgs = UnnamedArgsDefs(listOf(MacroUnnamedArgDef("n", type = listOf(MacroValueType.INTEGER)))),
            strictArgs = false,
            handler = { "ran:${it.unnamedArgs[0]}" },
        ))
        val log = CollectingMacroLog()
        assertEquals("ran:x", execute(registry, "soft", listOf("x"), log))
        assertEquals("Macro \"soft\" (position 1) argument \"n\" expected type integer but got value \"x\".", log.warnings.single().message)
    }

    @Test
    fun handlerResultNormalized() {
        val registry = MacroRegistry()
        registry.registerMacro("n5", options(handler = { 5.0 }))
        registry.registerMacro("nn", options(handler = { null }))
        registry.registerMacro("nl", options(handler = { listOf("a", 1.0) }))
        registry.registerMacro("nb", options(handler = { true }))
        assertEquals("5", execute(registry, "n5"))
        assertEquals("", execute(registry, "nn"))
        assertEquals("[\"a\",1]", execute(registry, "nl"))
        assertEquals("true", execute(registry, "nb"))
    }

    @Test
    fun defOverrideBypassesRegistry() {
        val registry = MacroRegistry()
        val override = buildMacroDefFromOptions("ghost", options(handler = { "boo" }))
        assertEquals("boo", execute(registry, "ghost", defOverride = override)) // 未注册也可经 override 执行
    }

    @Test
    fun identifierValidity() {
        assertTrue(isIdentifierValid("abc-1_2"))
        assertTrue(isIdentifierValid("//")) // 注释宏特例
        assertFalse(isIdentifierValid("//", allowComment = false))
        assertFalse(isIdentifierValid("1abc"))
        assertFalse(isIdentifierValid("-abc"))
        assertFalse(isIdentifierValid(""))
        assertFalse(isIdentifierValid("   ")) // jsTrim 后空白 → false
        assertFalse(isIdentifierValid("  spaced  ")) // 正则对 RAW 名判定（空格不合法）
    }
}
