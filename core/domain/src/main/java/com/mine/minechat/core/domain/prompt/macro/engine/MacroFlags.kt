package com.mine.minechat.core.domain.prompt.macro.engine

// 宏执行标志：ST MacroFlags.js 移植；`!` `?` `~` `>` 为 ST 占位（词法识别、求值不消费），
// `/`（scoped 闭合）与 `#`（保留空白）已实现。
enum class MacroFlagType(val symbol: String) {
    // `!` 立即求值（ST TBD，v1 未实现）
    IMMEDIATE("!"),

    // `?` 延迟求值（ST TBD，v1 未实现）
    DELAYED("?"),

    // `~` 重求值（ST TBD，v1 未实现）
    REEVALUATE("~"),

    // `>` 过滤器标志：宏体内 `|` 按输出过滤器解释（ST 仅解析，求值未实现）
    FILTER(">"),

    // `/` scoped 宏的闭合块标记（已实现）
    CLOSING_BLOCK("/"),

    // `#` 保留空白（不自动 trim scoped 内容；已实现）
    PRESERVE_WHITESPACE("#"),
    ;

    companion object {
        fun bySymbol(symbol: String): MacroFlagType? = entries.firstOrNull { it.symbol == symbol }
    }
}

// 标志解析结果（对应 ST MacroFlags typedef；全默认值即 ST createEmptyFlags()）。
data class MacroFlags(
    val immediate: Boolean = false,
    val delayed: Boolean = false,
    val reevaluate: Boolean = false,
    val filter: Boolean = false,
    val closingBlock: Boolean = false,
    val preserveWhitespace: Boolean = false,
    val raw: List<String> = emptyList(),
) {
    // ST hasAnyFlag(flags)
    val hasAny: Boolean get() = raw.isNotEmpty()
}

// ST parseFlags：符号集合被词法封闭，未知符号按内部不变量破坏处理。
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
