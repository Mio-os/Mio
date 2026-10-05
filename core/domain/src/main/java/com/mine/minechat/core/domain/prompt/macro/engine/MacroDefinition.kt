package com.mine.minechat.core.domain.prompt.macro.engine

/**
 * 宏定义类型族 —— ST `MacroRegistry.js` typedef 移植（方案 §10.5③/D4）。
 *
 * D4 跳过：MacroCategory（文档/自动补全 UI）、description/returns/returnType/displayOverride/
 * exampleUsage/sampleValue 元数据（MacroBrowser 消费）、MacroSource + detectMacroSource
 * （浏览器调用栈检测）——全部不进 Kotlin 类型。
 * JS typeof 形态校验（must be a string/boolean/object…）在强类型下不可达 → 不移植（禁冗余）；
 * **语义**校验（标识符、别名冲突、optional 后缀、type 枚举、list min/max）逐条保留，message 逐字节。
 */

/** ST MacroValueType（参数/返回值类型枚举；returnType 的文档用途不消费，仅参数校验用）。 */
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

/**
 * ST MacroUnnamedArgDef（归一化后形态：name 已 trim、type 恒为列表）。
 * 单类型与数组类型统一 List 建模 —— JS 消息渲染 `${argDef.type}` 对数组即 join(",")，
 * `listOf(INTEGER)` 渲染 "integer" 与 JS 单值一致，逐字节等价。
 */
data class MacroUnnamedArgDef(
    val name: String,
    val optional: Boolean = false,
    val defaultValue: String? = null,
    val type: List<MacroValueType> = listOf(MacroValueType.STRING),
)

/** ST MacroListSpec（list 尾巴参数：min 起、max 止（null=无限））。 */
data class MacroListSpec(val min: Int = 0, val max: Int? = null)

/** ST MacroAliasDef / MacroResolvedAlias（输入与归一化后同形，合并建模）。 */
data class MacroAlias(val alias: String, val visible: Boolean = true)

/** ST MacroHandler `(context) => any`（结果一律经 normalizeMacroResult 归一为 String）。 */
typealias MacroHandler = (MacroExecutionContext) -> Any?

/**
 * ST MacroDefinitionOptions（注册入参）。
 * handler 可空 —— 复刻 ST 动态宏 `{unnamedArgs:1}` 无 handler 的 'not defined correctly' 形态。
 * JS 的 unnamedArgs 数字/数组双形态 → sealed [UnnamedArgsSpec]；list 布尔糖（true ≡ {0,null}）
 * 在强类型下退化，直接 [MacroListSpec]?。
 */
data class MacroDefinitionOptions(
    val aliases: List<MacroAlias>? = null,
    val unnamedArgs: UnnamedArgsSpec? = null,
    val list: MacroListSpec? = null,
    val strictArgs: Boolean = true,
    val delayArgResolution: Boolean = false,
    val handler: MacroHandler? = null,
)

/** options.unnamedArgs 双形态：数量（全必填，泛型 arg1..argN）或显式定义列表。 */
sealed interface UnnamedArgsSpec

/** ST `unnamedArgs: number`（非负整数；min=max=N + 泛型 string 定义）。 */
data class UnnamedArgsCount(val count: Int) : UnnamedArgsSpec

/** ST `unnamedArgs: MacroUnnamedArgDef[]`（optional 必须为后缀）。 */
data class UnnamedArgsDefs(val defs: List<MacroUnnamedArgDef>) : UnnamedArgsSpec

/**
 * ST MacroDefinition（注册表条目；别名条目 = copy(name=别名原样大小写, aliasOf=主名)）。
 * metadata/source 字段按 D4 裁剪（见文件头）。
 */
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

/**
 * Walker → Registry 的调用载荷（ST Walker 内部 MacroCall；命名避让 AST [MacroCall]）。
 * [range] 相对当前求值上下文文本；[globalOffset] = 顶层原文绝对偏移（{{pick}} 确定性播种用）。
 * delayArgResolution 时 [args] 即原文（未解析），否则为嵌套宏已求值文本。
 */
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

/**
 * ST MacroExecutionContext —— handler 收到的全部上下文。
 * cstNode 不移植（ST 定义无一消费，D4）；namedArgs 恒 null（ST :433 命名参数未实现，契约保真）。
 * [resolve] = (text, offsetDelta) → 以同 env 求值，contextOffset = globalOffset + delta。
 */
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
    /** trimContent 缺省形态（ST `(content) => trimScopedContent(content)`，trimIndent=true）。 */
    fun trimContent(content: String): String = trimContent(content, true)

    /** resolve 缺省形态（ST offsetDelta=0）。 */
    fun resolve(text: String): String = resolve(text, 0)
}

/**
 * ST buildMacroDefFromOptions（MacroRegistry.js :484-680）：注册选项 → 归一化 [MacroDefinition]。
 * 校验失败一律 throw IllegalArgumentException —— 调用方 registerMacro 捕获 → RegisterError + null，
 * resolveMacro（动态宏）捕获 → RuntimeWarning 'has invalid options'。message 逐字节对照 ST。
 * 不移植（强类型不可达/D4）：JS typeof 形态校验（options 非空对象、aliases 必须数组、
 * unnamedArgs 双形态 else、list 布尔糖、strictArgs/delayArgResolution typeof、type 枚举校验），
 * category/description/returns/returnType/displayOverride/exampleUsage/sampleValue 元数据
 *（MacroBrowser 文档 UI 专用，D4）。
 */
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
                    // ST :549 —— 空数组归一 'string'（此处 List 建模：空表 → listOf(STRING)）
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
