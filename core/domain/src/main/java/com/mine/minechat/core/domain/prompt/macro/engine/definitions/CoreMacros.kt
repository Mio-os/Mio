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

// 核心内建宏 —— ST core-macros.js registerCoreMacros 移植；注册顺序逐字节对照 ST
// input/banned 为桩 ''；roll/random 注入随机源，pick 用同种子链确定性重建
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

// space/newline 的 count 参数定义（optional，缺省 '1'）
private fun countArgDef() = MacroUnnamedArgDef(
    name = "count",
    optional = true,
    defaultValue = "1",
    type = listOf(MacroValueType.INTEGER),
)

// ST ' '.repeat(Number(count ?? 1))：count 非法 → 抛错同路复刻（resolveMacro 捕获后回原文）
private fun jsRepeat(unit: String, count: String): String {
    val n = MacroCoercion.jsToNumber(count)
    if (n < 0 || n > Int.MAX_VALUE) throw IllegalArgumentException("Invalid string length")
    return unit.repeat(n.toInt())
}

// ST readSingleArgsRandomList：含 `::` 按其切分，否则按逗号切分（`\,` 保护还原）
private fun readSingleArgsRandomList(listString: String): List<String> {
    if (listString.contains("::")) {
        return listString.split("::").map { MacroCoercion.jsTrim(it) }
    }
    return listString
        .replace("\\,", COMMA_PLACEHOLDER)
        .split(',')
        .map { MacroCoercion.jsTrim(it).replace(COMMA_PLACEHOLDER, ",") }
}

// ST 占位符（U+FFFD 以码位拼接，避免源码转义歧义）
private val COMMA_PLACEHOLDER = "##" + 0xFFFD.toChar() + "COMMA" + 0xFFFD.toChar() + "##"

// ST /^\d+$/（全串匹配）
private val DIGITS_ONLY = Regex("\\d+")
