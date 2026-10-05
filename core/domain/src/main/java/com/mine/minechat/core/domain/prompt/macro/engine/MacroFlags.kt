package com.mine.minechat.core.domain.prompt.macro.engine

/**
 * 宏执行标志 —— ST `MacroFlags.js` 移植（方案 §10.5②，阶段 1 词法占位）。
 *
 * - `!` `?` `~`：ST 标 TBD（v1 未实现）—— 词法识别、求值不消费（D4 跳过清单）；
 * - `>`：affectsParser=true（改变 `|` 的解释），过滤器求值 ST 未实现，仅解析占位；
 * - `/` `#`：ST 已实现（scoped 闭合块 / 保留空白），阶段 3 Walker 移植后生效。
 *
 * MacroFlagDefinitions 元数据（name/description，MacroBrowser UI 消费）不移植（D4：跳过 UI）。
 * 变量前缀 `.` `$` 不是 flag（ST 原注：触发变量表达式解析分支，见 Var tokens）。
 */
enum class MacroFlagType(val symbol: String) {
    /** `!` 立即求值（ST TBD，v1 未实现） */
    IMMEDIATE("!"),

    /** `?` 延迟求值（ST TBD，v1 未实现） */
    DELAYED("?"),

    /** `~` 重求值（ST TBD，v1 未实现） */
    REEVALUATE("~"),

    /** `>` 过滤器标志：宏体内 `|` 按输出过滤器解释（ST 仅解析，求值未实现） */
    FILTER(">"),

    /** `/` scoped 宏的闭合块标记（已实现） */
    CLOSING_BLOCK("/"),

    /** `#` 保留空白（不自动 trim scoped 内容；兼容旧 handlebars 风格 `{{#if}}`，已实现） */
    PRESERVE_WHITESPACE("#"),
    ;

    companion object {
        fun bySymbol(symbol: String): MacroFlagType? = entries.firstOrNull { it.symbol == symbol }
    }
}

/**
 * 标志解析结果（对应 ST MacroFlags typedef）。
 * [raw] = 按出现顺序的原始符号；全默认值即 ST createEmptyFlags()。
 */
data class MacroFlags(
    val immediate: Boolean = false,
    val delayed: Boolean = false,
    val reevaluate: Boolean = false,
    val filter: Boolean = false,
    val closingBlock: Boolean = false,
    val preserveWhitespace: Boolean = false,
    val raw: List<String> = emptyList(),
) {
    /** ST hasAnyFlag(flags) */
    val hasAny: Boolean get() = raw.isNotEmpty()
}

/**
 * ST parseFlags(flagSymbols) 移植（含「未知符号也进 raw」之外的全部语义）。
 * 符号集合被词法封闭：Macro.Flag pattern `[!?~#/]` + FilterFlag `>` 恰好产出六个枚举值，
 * ST 的未知符号 console.warn 分支自 lexer/parser 路径不可达，故不移植（禁冗余兜底），
 * 违规输入按内部不变量破坏处理。
 */
fun parseFlags(flagSymbols: List<String>): MacroFlags {
    var immediate = false
    var delayed = false
    var reevaluate = false
    var filter = false
    var closingBlock = false
    var preserveWhitespace = false
    for (symbol in flagSymbols) {
        when (MacroFlagType.bySymbol(symbol)) {
            MacroFlagType.IMMEDIATE -> immediate = true
            MacroFlagType.DELAYED -> delayed = true
            MacroFlagType.REEVALUATE -> reevaluate = true
            MacroFlagType.FILTER -> filter = true
            MacroFlagType.CLOSING_BLOCK -> closingBlock = true
            MacroFlagType.PRESERVE_WHITESPACE -> preserveWhitespace = true
            null -> error("Unknown macro flag symbol: $symbol")
        }
    }
    return MacroFlags(
        immediate = immediate,
        delayed = delayed,
        reevaluate = reevaluate,
        filter = filter,
        closingBlock = closingBlock,
        preserveWhitespace = preserveWhitespace,
        raw = flagSymbols,
    )
}
