package com.mine.minechat.core.domain.prompt.macro.engine

import com.mine.minechat.core.domain.prompt.macro.engine.definitions.registerBuiltinMacros
import kotlin.random.Random

/**
 * 关系型用例移植（阶段 5 Gate E2 后半）共用装具 —— 语料 macro_relational_cases.md
 * （ST 官方 e2e 对活体 ST 1.18.0 收割 46 例；禁止手推期望值：MD run 输出即活体证据）。
 *
 * 总账：37 移植 + 9 N/A。
 * - 移植：Pick 7（MacroEngineRelationalPickTest）/ Registry 11 = list-bounds 1 +
 *   类型校验 2 + flags 3 + scoped 5（MacroEngineRelationalRegistryTest）/
 *   Dynamic 12（MacroEngineRelationalDynamicTest）/ Delayed 非确定 7
 *   （MacroEngineRelationalDelayedTest）。
 * - N/A ①：Pre/Post Processor Registration 8 例 —— e2e 操演 add/removePreProcessor /
 *   add/removePostProcessor 注册 API；MacroEngine.kt 阶段 3 裁决「核心处理器固化为私有
 *   管线（add/removeProcessor API 无消费者，不移植 —— 禁冗余）」；固定管线的顺序语义
 *   已由 Legacy compatibility golden 覆盖。
 * - N/A ②：numeric 动态宏 1 例（dynamicMacros:{num:42} → 'Value: 42'）—— ST
 *   MacroEngine.js :199-209 对 number/boolean 自标 "unsupported number/boolean
 *   format"（仍经 String(impl ?? '') 兜出）；sealed [DynamicMacroValue]
 *   （String/Handler/Options）值域不可表达，MacroEngine.kt KDoc 裁决该分支强类型下
 *   不可达、不移植。
 *
 * harness 复刻 ST e2e 两种形态：
 * - [evaluateWithEngine]（:3306-3326）：rawEnv={content:input, name1Override:'User',
 *   name2Override:'Character'}；
 * - [evaluateBare]（:713-875 / :879-1366 / :1413-1512 等内联 page.evaluate）：rawEnv
 *   按各测原样构造（content 常为 '' 或输入原文，dynamicMacros/variables 按需注入）。
 *
 * ST 全局 MacroRegistry（内建已挂）≡ [builtinRegistry]；ST 全局 chat 变量表 ≡ 每测
 * 注入新鲜 MapVariableStore（MineChat 无全局态；delayed 测试 ST 以时间戳随机 id 防串测，
 * 隔离仓库下退化为固定 id，期望值仍逐字取自收割证据）。
 *
 * pick 种子链（R-12）：seedrandom 为 ARC4 不可复刻 → Random(finalSeed) 确定性同构；
 * seed 串 chatIdHash-contentHash-globalOffset[-rerollSeed] 精确对拍收割证据（验证
 * cyrb53 getStringHash 移植 + globalOffset 透传），pick 值作性质断言（∈ 选项）。
 * TEST_CHAT_ID_HASH=123456 为 e2e beforeEach（:637,:679-686）注入
 * chat_metadata.chat_id_hash 的固定值，[testablePick] handler 内硬编码，忠实 ST 测试注入点。
 */
internal object RelationalHarness {

    /** e2e beforeEach 注入的 chat_metadata.chat_id_hash（TEST_CHAT_ID_HASH，:637）。 */
    const val TEST_CHAT_ID_HASH = "123456"

    private val SEED_REGEX = Regex("seed:([^|]+)")
    private val PICK_REGEX = Regex("pick:(\\w+)")

    /** ST 页面级全局 MacroRegistry（内建全挂）≡ 新 registry + registerBuiltinMacros（Random(42) 与 golden 一致）。 */
    fun builtinRegistry(): MacroRegistry = MacroRegistry().also { registerBuiltinMacros(it, Random(42)) }

    /** ST e2e evaluateWithEngine（:3306-3326）。 */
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

    /** ST e2e 内联 page.evaluate 形态：rawEnv 由各测现场构造（content 可与被求值 input 不同）。 */
    fun evaluateBare(
        input: String,
        rawEnv: MacroEnvRawContext,
        registry: MacroRegistry = builtinRegistry(),
        log: CollectingMacroLog = CollectingMacroLog(),
    ): Pair<String, CollectingMacroLog> {
        val env = MacroEnvBuilder.buildFromRawEnv(rawEnv)
        return MacroEngine(registry).evaluate(input, env, log = log) to log
    }

    /**
     * ST e2e registerTestablePick（:645-677）：重建种子链并返回 'seed:<链>|pick:<值>'。
     * [chatIdHash] 硬编码 TEST_CHAT_ID_HASH（beforeEach 注入点）；rerollSeed 未设 → null 被滤除。
     */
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

    /** e2e 同名 regex 'seed:([^|]+)' 抽取。 */
    fun seedOf(part: String): String = requireNotNull(SEED_REGEX.find(part)) { "no seed in [$part]" }.groupValues[1]

    /** e2e 同名 regex 'pick:(\w+)' 抽取。 */
    fun pickOf(part: String): String = requireNotNull(PICK_REGEX.find(part)) { "no pick in [$part]" }.groupValues[1]

    /** e2e 的 w.includes(...) 风格 warning 过滤（全部子串命中）。 */
    fun warningsContaining(log: CollectingMacroLog, vararg substrings: String): List<MacroLogEntry> =
        log.warnings.filter { entry -> substrings.all { entry.message.contains(it) } }
}
