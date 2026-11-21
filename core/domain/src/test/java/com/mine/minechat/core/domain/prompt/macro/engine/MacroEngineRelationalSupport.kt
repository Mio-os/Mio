package com.mine.minechat.core.domain.prompt.macro.engine

import com.mine.minechat.core.domain.prompt.macro.engine.definitions.registerBuiltinMacros
import kotlin.random.Random

// 关系型宏用例（移植自 ST e2e 收割语料）的共用测试装具：提供 e2e 两种求值入口的等价复刻，
// 以及可复刻的 pick 种子链；期望值一律逐字取自活体收割证据，禁止手推。
internal object RelationalHarness {

    // e2e beforeEach 注入的 chat_metadata.chat_id_hash 固定值。
    const val TEST_CHAT_ID_HASH = "123456"

    private val SEED_REGEX = Regex("seed:([^|]+)")
    private val PICK_REGEX = Regex("pick:(\\w+)")

    // ST 页面级全局注册表（内建全挂）的等价物。
    fun builtinRegistry(): MacroRegistry = MacroRegistry().also { registerBuiltinMacros(it, Random(42)) }

    // ST e2e evaluateWithEngine 形态的求值入口。
    fun evaluateWithEngine(
        input: String,
        registry: MacroRegistry = builtinRegistry(),
        log: CollectingMacroLog = CollectingMacroLog(),
    ): Pair<String, CollectingMacroLog> {
        val env = MacroEnvBuilder.buildFromRawEnv(
            MacroEnvRawContext(content = input, name1Override = "User", name2Override = "Character"),
        )
        return MacroEngine(registry).evaluate(input, env, log = log) to log
    }

    // ST e2e 内联 page.evaluate 形态：rawEnv 由各测现场构造。
    fun evaluateBare(
        input: String,
        rawEnv: MacroEnvRawContext,
        registry: MacroRegistry = builtinRegistry(),
        log: CollectingMacroLog = CollectingMacroLog(),
    ): Pair<String, CollectingMacroLog> {
        val env = MacroEnvBuilder.buildFromRawEnv(rawEnv)
        return MacroEngine(registry).evaluate(input, env, log = log) to log
    }

    // ST e2e registerTestablePick 等价：重建种子链并返回 'seed:<链>|pick:<值>'。
    fun testablePick(): MacroDefinitionOptions = MacroDefinitionOptions(
        list = MacroListSpec(),
        handler = { ctx ->
            val list = ctx.list.orEmpty()
            val rerollSeed: String? = null // chat_metadata.pick_reroll_seed || null（e2e 未设）
            val combinedSeedString = listOfNotNull(
                TEST_CHAT_ID_HASH,
                ctx.env.contentHash.toString(),
                ctx.globalOffset.toString(),
                rerollSeed,
            ).joinToString("-") // filter(it !== null).join('-')
            val finalSeed = MacroEnvBuilder.getStringHash(combinedSeedString)
            val randomIndex = (Random(finalSeed).nextDouble() * list.size).toInt() // seedrandom 同构（R-12）
            "seed:$combinedSeedString|pick:${list[randomIndex]}"
        },
    )

    // 用 'seed:([^|]+)' 抽取种子串。
    fun seedOf(part: String): String = requireNotNull(SEED_REGEX.find(part)) { "no seed in [$part]" }.groupValues[1]

    // 用 'pick:(\w+)' 抽取 pick 值。
    fun pickOf(part: String): String = requireNotNull(PICK_REGEX.find(part)) { "no pick in [$part]" }.groupValues[1]

    // 过滤出 message 含全部给定子串的 warning。
    fun warningsContaining(log: CollectingMacroLog, vararg substrings: String): List<MacroLogEntry> =
        log.warnings.filter { entry -> substrings.all { entry.message.contains(it) } }
}
