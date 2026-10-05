package com.mine.minechat.core.domain.prompt.macro.engine.definitions

import com.mine.minechat.core.domain.prompt.macro.engine.DiceRoll
import com.mine.minechat.core.domain.prompt.macro.engine.MacroAlias
import com.mine.minechat.core.domain.prompt.macro.engine.MacroCoercion
import com.mine.minechat.core.domain.prompt.macro.engine.MacroDefinitionOptions
import com.mine.minechat.core.domain.prompt.macro.engine.MacroEnvBuilder
import com.mine.minechat.core.domain.prompt.macro.engine.MacroListSpec
import com.mine.minechat.core.domain.prompt.macro.engine.MacroRegistry
import com.mine.minechat.core.domain.prompt.macro.engine.MacroUnnamedArgDef
import com.mine.minechat.core.domain.prompt.macro.engine.MacroValueType
import com.mine.minechat.core.domain.prompt.macro.engine.UnnamedArgsDefs
import kotlin.random.Random

/**
 * 核心内建宏 —— ST `definitions/core-macros.js` registerCoreMacros 移植（方案 §3/§10.6）。
 *
 * 注册顺序逐字节对照 ST：space → newline → noop → trim → if/else（[registerIfElseMacros]）
 * → input → maxPrompt → maxContext → maxResponse → reverse → `//` → roll → random → pick
 * → banned → outlet。category/description/returns/exampleUsage/displayOverride/sampleValue
 * 元数据按 D4 不移植（MacroBrowser UI 专用）。
 *
 * 结构适配（均文档化）：
 * - space/newline `' '.repeat(Number(count ?? 1))`：JS 负数/超长 RangeError（→ resolveMacro
 *   InternalError + 原文）以 [jsRepeat] 复刻，JVM Int 域外同路拒绝；
 * - roll/random 的 Math.random / seedrandom(entropy:true) 非确定 → 注入 [random]（R-12 性质
 *   等价，golden 固定种子）；pick 的 seedrandom(String(finalSeed)) 不可复刻 → 同种子链
 *   Random(finalSeed) 确定性重建（R-12：同 chat/内容/位置/reroll 稳定，分布不逐位对齐）；
 * - input = DOM 桩 ''（§10.6：无 send_textarea）；banned = textgen 副作用桩 ''（main_api 永不
 *   textgenerationwebui，引号剥离的唯一消费点在该不可达分支内）；
 * - maxPrompt 系 = String(getMax*Tokens()) 直移（R-21a：ST 两引擎源码均无 0→'' 规则）；
 *   getMaxPromptTokens = maxContext − maxResponse（script.js）。
 */
internal fun registerCoreMacros(registry: MacroRegistry, random: Random) {

    // {{space}} -> ' ' × count
    registry.registerMacro("space", MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(countArgDef())),
        handler = { ctx -> jsRepeat(" ", ctx.unnamedArgs.getOrNull(0) ?: "1") },
    ))

    // {{newline}} -> '\n' × count
    registry.registerMacro("newline", MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(countArgDef())),
        handler = { ctx -> jsRepeat("\n", ctx.unnamedArgs.getOrNull(0) ?: "1") },
    ))

    // {{noop}} -> ''
    registry.registerMacro("noop", MacroDefinitionOptions(handler = { "" }))

    // {{trim}}：scoped → 返回内容（引擎已自动 trim）；非 scoped → 原文标记（后处理 legacy-trim 吞换行）
    registry.registerMacro("trim", MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(MacroUnnamedArgDef(name = "content", optional = true))),
        handler = { ctx -> if (ctx.isScoped) ctx.unnamedArgs.getOrNull(0) ?: "" else "{{trim}}" },
    ))

    // {{if}}/{{else}}（splitOnTopLevelElse 独立成件）
    registerIfElseMacros(registry)

    // {{input}} -> 输入框当前文本；DOM 桩 ''（§10.6）
    registry.registerMacro("input", MacroDefinitionOptions(handler = { "" }))

    // {{maxPrompt}} = maxContext − maxResponse
    registry.registerMacro("maxPrompt", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("maxPromptTokens")),
        handler = { ctx -> (ctx.env.maxContext - ctx.env.maxResponse).toString() },
    ))

    // {{maxContext}}
    registry.registerMacro("maxContext", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("maxContextTokens")),
        handler = { ctx -> ctx.env.maxContext.toString() },
    ))

    // {{maxResponse}}
    registry.registerMacro("maxResponse", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("maxResponseTokens")),
        handler = { ctx -> ctx.env.maxResponse.toString() },
    ))

    // {{reverse}} —— Array.from 按码位迭代（代理对不拆），逆序 join
    registry.registerMacro("reverse", MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(MacroUnnamedArgDef(name = "value"))),
        handler = { ctx ->
            val codePoints = ctx.unnamedArgs[0].codePoints().toArray()
            var i = 0
            var j = codePoints.size - 1
            while (i < j) {
                val t = codePoints[i]
                codePoints[i] = codePoints[j]
                codePoints[j] = t
                i++
                j--
            }
            String(codePoints, 0, codePoints.size)
        },
    ))

    // {{//}} 注释宏：吞任意参数恒 ''（list + strictArgs:false）
    registry.registerMacro("//", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("comment", visible = false)),
        unnamedArgs = UnnamedArgsDefs(listOf(MacroUnnamedArgDef(name = "comment"))),
        list = MacroListSpec(),
        strictArgs = false,
        handler = { "" },
    ))

    // {{roll 1d20}} —— droll 语法；纯数字视作 1dX
    registry.registerMacro("roll", MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(MacroUnnamedArgDef(name = "formula"))),
        handler = { ctx ->
            var formula = ctx.unnamedArgs[0]
            if (DIGITS_ONLY.matches(formula)) formula = "1d$formula"
            if (!DiceRoll.validate(formula)) {
                ctx.warn("Invalid roll formula: $formula")
                ""
            } else {
                DiceRoll.roll(formula, random)?.let { it.total.toString() } ?: "" // false → ''（validate 后不可达，契约保真）
            }
        },
    ))

    // {{random::a::b}} —— 每次求值重掷（ST seedrandom entropy:true → 注入 random）
    registry.registerMacro("random", MacroDefinitionOptions(
        list = MacroListSpec(),
        handler = { ctx ->
            var list = ctx.list.orEmpty() // def.list 非 null → ctx.list 恒非 null（类型解包）
            if (list.size == 1) list = readSingleArgsRandomList(list[0])
            if (list.isEmpty()) {
                ""
            } else {
                list[(random.nextDouble() * list.size).toInt()] // Math.floor(rng() * len)
            }
        },
    ))

    // {{pick::a::b}} —— 按 chat/内容/全局偏移（+reroll 种子）确定性选择
    registry.registerMacro("pick", MacroDefinitionOptions(
        list = MacroListSpec(),
        handler = { ctx ->
            var list = ctx.list.orEmpty()
            if (list.size == 1) list = readSingleArgsRandomList(list[0])
            if (list.isEmpty()) {
                ""
            } else {
                val env = ctx.env
                val chatIdHash = MacroEnvBuilder.getStringHash(env.chatId) // getChatIdHash（缓存为性能细节）
                val rerollSeed = env.pickRerollSeed?.takeIf { it != 0L } // chat_metadata.pick_reroll_seed || null
                val combinedSeedString = listOfNotNull(
                    chatIdHash.toString(),
                    env.contentHash.toString(),
                    ctx.globalOffset.toString(),
                    rerollSeed?.toString(),
                ).joinToString("-") // filter(it !== null).join('-')
                val finalSeed = MacroEnvBuilder.getStringHash(combinedSeedString)
                val rng = Random(finalSeed) // seedrandom(String(finalSeed)) 不可复刻 → 确定性同构（R-12）
                list[(rng.nextDouble() * list.size).toInt()]
            }
        },
    ))

    // {{banned::word}} —— textgen 后端禁词登记；副作用桩 ''（§10.6，见文件头）
    registry.registerMacro("banned", MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(MacroUnnamedArgDef(name = "word"))),
        handler = { "" },
    ))

    // {{outlet::key}} —— extension_prompts[CUSTOM_WI_OUTLET(key)]?.value || '' → env.outlets
    registry.registerMacro("outlet", MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(MacroUnnamedArgDef(name = "key"))),
        handler = { ctx ->
            val key = ctx.unnamedArgs[0]
            if (key.isEmpty()) "" else ctx.env.outlets[key].orEmpty() // !outlet → ''；value || ''
        },
    ))
}

/** space/newline 的 count 参数（optional，defaultValue '1'，INTEGER —— 文档用途，registry 不回填）。 */
private fun countArgDef() = MacroUnnamedArgDef(
    name = "count",
    optional = true,
    defaultValue = "1",
    type = listOf(MacroValueType.INTEGER),
)

/**
 * ST `' '.repeat(Number(count ?? 1))`：count<0 或超 V8 字符串上限 → JS RangeError →
 * resolveMacro 捕获 → InternalError + 原文；此处 IllegalArgumentException 同路复刻。
 * JVM Int 域（2^31−1）低于 V8 上限（2^32−24），中间区间同路拒绝（Android 防 OOM 崩溃；
 * 文档化偏差，正常语料 count 为个位数）。INTEGER 类型校验已保证整数值，NaN/小数不可达。
 */
private fun jsRepeat(unit: String, count: String): String {
    val n = MacroCoercion.jsToNumber(count)
    if (n < 0 || n > Int.MAX_VALUE) throw IllegalArgumentException("Invalid string length")
    return unit.repeat(n.toInt())
}

/**
 * ST readSingleArgsRandomList：含 `::` 优先按其切分（{{random:a::b::c}} 单冒号旧式），
 * 否则按逗号切分、`\,` 经占位符保护再还原。trim = JS trim（含 NBSP/BOM → jsTrim）。
 */
private fun readSingleArgsRandomList(listString: String): List<String> {
    if (listString.contains("::")) {
        return listString.split("::").map { MacroCoercion.jsTrim(it) }
    }
    return listString
        .replace("\\,", COMMA_PLACEHOLDER)
        .split(',')
        .map { MacroCoercion.jsTrim(it).replace(COMMA_PLACEHOLDER, ",") }
}

/** ST 占位符 `##�COMMA�##`（U+FFFD 以码位拼接，避免源码转义歧义）。 */
private val COMMA_PLACEHOLDER = "##" + 0xFFFD.toChar() + "COMMA" + 0xFFFD.toChar() + "##"

/** ST `/^\d+$/`（matches = 全串匹配）。 */
private val DIGITS_ONLY = Regex("\\d+")
