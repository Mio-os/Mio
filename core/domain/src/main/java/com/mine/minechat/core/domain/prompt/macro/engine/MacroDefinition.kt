package com.mine.minechat.core.domain.prompt.macro.engine

// 宏定义类型族：ST MacroRegistry.js typedef 的 Kotlin 移植，供宏注册与求值使用。

// ST MacroValueType：参数/返回值类型枚举（仅参数校验用）。
enum class MacroValueType(val stValue: String) {
    STRING("string"),
    INTEGER("integer"),
    NUMBER("number"),
    BOOLEAN("boolean"),
    ;

    companion object {
        fun byStValue(value: String): MacroValueType? = entries.firstOrNull { it.stValue == value }
    }
}

// ST MacroUnnamedArgDef：归一化后的参数定义（type 统一 List 建模，渲染与 JS 逐字节等价）。
data class MacroUnnamedArgDef(
    val name: String,
    val optional: Boolean = false,
    val defaultValue: String? = null,
    val type: List<MacroValueType> = listOf(MacroValueType.STRING),
)

// ST MacroListSpec：list 尾巴参数（min 起、max 止，null=无限）。
data class MacroListSpec(val min: Int = 0, val max: Int? = null)

// ST MacroAliasDef：别名定义。
data class MacroAlias(val alias: String, val visible: Boolean = true)

// ST MacroHandler：宏执行函数，结果经 normalizeMacroResult 归一为 String。
typealias MacroHandler = (MacroExecutionContext) -> Any?

// ST MacroDefinitionOptions：注册入参（handler 可空，复刻 ST 动态宏无 handler 形态）。
data class MacroDefinitionOptions(
    val aliases: List<MacroAlias>? = null,
    val unnamedArgs: UnnamedArgsSpec? = null,
    val list: MacroListSpec? = null,
    val strictArgs: Boolean = true,
    val delayArgResolution: Boolean = false,
    val handler: MacroHandler? = null,
)

// options.unnamedArgs 双形态：数量（全必填）或显式定义列表。
sealed interface UnnamedArgsSpec

// ST `unnamedArgs: number` 形态（非负整数）。
data class UnnamedArgsCount(val count: Int) : UnnamedArgsSpec

// ST `unnamedArgs: MacroUnnamedArgDef[]` 形态（optional 必须为后缀）。
data class UnnamedArgsDefs(val defs: List<MacroUnnamedArgDef>) : UnnamedArgsSpec

// ST MacroDefinition：注册表条目（别名条目 = copy(name=别名, aliasOf=主名)）。
data class MacroDefinition(
    val name: String,
    val aliases: List<MacroAlias> = emptyList(),
    val minArgs: Int = 0,
    val maxArgs: Int = 0,
    val unnamedArgDefs: List<MacroUnnamedArgDef> = emptyList(),
    val list: MacroListSpec? = null,
    val strictArgs: Boolean = true,
    val delayArgResolution: Boolean = false,
    val handler: MacroHandler,
    val aliasOf: String? = null,
    val aliasVisible: Boolean? = null,
)

// Walker → Registry 的调用载荷；range 相对当前上下文，globalOffset 为顶层原文偏移（{{pick}} 播种用）。
data class MacroInvocation(
    val name: String,
    val args: List<String>,
    val rawArgs: List<String>,
    val rawInner: String,
    val rawWithBraces: String,
    val flags: MacroFlags,
    val isScoped: Boolean = false,
    val env: MacroEnv,
    val range: IntRange,
    val globalOffset: Int,
)

// ST MacroExecutionContext：handler 收到的执行上下文（namedArgs 恒 null，契约保真）。
class MacroExecutionContext(
    val name: String,
    val args: List<String>,
    val unnamedArgs: List<String>,
    val list: List<String>?,
    val namedArgs: Map<String, String>? = null,
    val flags: MacroFlags,
    val isScoped: Boolean,
    val raw: String,
    val rawOriginal: String,
    val rawArgs: List<String>,
    val env: MacroEnv,
    val range: IntRange,
    val globalOffset: Int,
    val normalize: (Any?) -> String,
    val trimContent: (String, Boolean) -> String,
    val resolve: (String, Int) -> String,
    val warn: (String) -> Unit,
) {
    // trimContent 缺省形态（trimIndent=true）。
    fun trimContent(content: String): String = trimContent(content, true)

    // resolve 缺省形态（offsetDelta=0）。
    fun resolve(text: String): String = resolve(text, 0)
}

// ST buildMacroDefFromOptions：注册选项归一化为 MacroDefinition，校验失败抛 IllegalArgumentException（message 对照 ST）。
internal fun buildMacroDefFromOptions(name: String, options: MacroDefinitionOptions): MacroDefinition {
    val trimmedName = MacroCoercion.jsTrim(name)
    if (!isIdentifierValid(trimmedName)) {
        throw IllegalArgumentException(
            "Macro name \"$trimmedName\" is invalid. Must start with a letter, followed by alphanumeric characters or hyphens.",
        )
    }
    val handler = options.handler
        ?: throw IllegalArgumentException("Macro \"$trimmedName\" options.handler must be a function.")

    val aliases = ArrayList<MacroAlias>()
    options.aliases?.forEachIndexed { i, aliasDef ->
        val aliasName = MacroCoercion.jsTrim(aliasDef.alias)
        if (aliasName.isEmpty()) {
            throw IllegalArgumentException("Macro \"$trimmedName\" options.aliases[$i].alias must be a non-empty string.")
        }
        if (!isIdentifierValid(aliasName)) {
            throw IllegalArgumentException(
                "Macro \"$trimmedName\" options.aliases[$i].alias \"$aliasName\" is invalid. " +
                    "Must start with a letter, followed by word chars or hyphens.",
            )
        }
        if (aliasName.lowercase() == trimmedName.lowercase()) {
            throw IllegalArgumentException("Macro \"$trimmedName\" options.aliases[$i].alias cannot be the same as the macro name (insensitive).")
        }
        aliases += MacroAlias(alias = aliasName, visible = aliasDef.visible)
    }

    var minArgs = 0
    var maxArgs = 0
    var unnamedArgDefs = emptyList<MacroUnnamedArgDef>()
    when (val spec = options.unnamedArgs) {
        is UnnamedArgsDefs -> {
            var foundOptional = false
            val normalized = ArrayList<MacroUnnamedArgDef>()
            spec.defs.forEachIndexed { index, def ->
                val defName = MacroCoercion.jsTrim(def.name)
                if (defName.isEmpty()) {
                    throw IllegalArgumentException(
                        "Macro \"$trimmedName\" options.unnamedArgs[$index].name must be a non-empty string when using argument definitions.",
                    )
                }
                if (foundOptional && !def.optional) {
                    throw IllegalArgumentException(
                        "Macro \"$trimmedName\" options.unnamedArgs[$index] is required but follows an optional argument. " +
                            "Optional args must be a suffix.",
                    )
                }
                if (def.optional) foundOptional = true
                normalized += MacroUnnamedArgDef(
                    name = defName,
                    optional = def.optional,
                    defaultValue = def.defaultValue?.let { MacroCoercion.jsTrim(it) },
                    type = if (def.type.isEmpty()) listOf(MacroValueType.STRING) else def.type,
                )
            }
            maxArgs = normalized.size
            val firstOptional = normalized.indexOfFirst { it.optional }
            minArgs = if (firstOptional == -1) maxArgs else firstOptional
            unnamedArgDefs = normalized
        }
        is UnnamedArgsCount -> {
            if (spec.count < 0) {
                throw IllegalArgumentException("Macro \"$trimmedName\" options.unnamedArgs must be a non-negative integer when provided.")
            }
            minArgs = spec.count
            maxArgs = spec.count
            unnamedArgDefs = (1..spec.count).map { MacroUnnamedArgDef(name = "arg$it") }
        }
        null -> Unit
    }

    val list = options.list
    if (list != null) {
        if (list.min < 0) {
            throw IllegalArgumentException("Macro \"$trimmedName\" options.list.min must be a non-negative integer when provided.")
        }
        val listMax = list.max
        if (listMax != null && listMax < list.min) {
            throw IllegalArgumentException("Macro \"$trimmedName\" options.list.max must be greater than or equal to options.list.min.")
        }
    }

    return MacroDefinition(
        name = trimmedName,
        aliases = aliases,
        minArgs = minArgs,
        maxArgs = maxArgs,
        unnamedArgDefs = unnamedArgDefs,
        list = list,
        strictArgs = options.strictArgs,
        delayArgResolution = options.delayArgResolution,
        handler = handler,
    )
}
