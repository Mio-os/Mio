package com.mine.minechat.core.domain.prompt.macro.engine

/**
 * 宏注册表 —— ST `MacroRegistry.js` 移植（方案 §10.5③④）。
 *
 * 结构差异：ST 为浏览器全局单例；MineChat 为**实例类**（测试隔离 + 阶段 6 门面装配注入）。
 * 不移植（D4/禁冗余）：getAllMacros + 过滤器（MacroBrowser UI）、detectMacroSource（调用栈
 * 检测，source 字段随之裁剪）、JS typeof 形态校验分支（强类型不可达）。
 * 查找一律 trim + lowercase；别名条目 = 主定义 copy(name=别名原样大小写, aliasOf=主名)。
 */
class MacroRegistry {

    private val macros = HashMap<String, MacroDefinition>()

    /** ST registerMacro：构建 + 注册主名与别名；任何失败 → RegisterError + null（宏不可用）。 */
    fun registerMacro(name: String, options: MacroDefinitionOptions, log: MacroLog = SilentMacroLog): MacroDefinition? {
        val trimmed = MacroCoercion.jsTrim(name)
        return try {
            val definition = buildMacroDefFromOptions(trimmed, options)
            registerMacroEntry(trimmed, definition, null, null, log)
            for (alias in definition.aliases) {
                registerMacroEntry(alias.alias, definition, trimmed, alias.visible, log)
            }
            definition
        } catch (e: Exception) {
            log.log(MacroLogKind.RegisterError, "Failed to register macro \"$trimmed\". The macro will not be available.")
            null
        }
    }

    /** ST registerMacroAlias：为既有宏注册别名（目标本身是别名时解析到主定义）。 */
    fun registerMacroAlias(
        targetMacroName: String,
        aliasName: String,
        visible: Boolean = true,
        log: MacroLog = SilentMacroLog,
    ): Boolean {
        val target = MacroCoercion.jsTrim(targetMacroName)
        val alias = MacroCoercion.jsTrim(aliasName)
        return try {
            if (!isIdentifierValid(alias)) {
                throw IllegalArgumentException(
                    "Alias name \"$alias\" is invalid. Must start with a letter, followed by alphanumeric characters or hyphens.",
                )
            }
            if (alias.lowercase() == target.lowercase()) {
                throw IllegalArgumentException("Alias name \"$alias\" cannot be the same as the target macro name (case insensitive).")
            }
            val targetDefinition = getMacro(target)
                ?: throw IllegalArgumentException("Target macro \"$target\" is not registered.")
            // ST :264-267 —— 目标本身是别名且其主定义已被注销 → throw（unregisterMacro 不级联删别名，路径可达）
            val primaryDefinition = targetDefinition.aliasOf?.let { aliasOf ->
                getMacro(aliasOf)
                    ?: throw IllegalArgumentException("Could not resolve primary definition for target macro \"$target\".")
            } ?: targetDefinition
            registerMacroEntry(alias, primaryDefinition, primaryDefinition.name, visible, log)
            true
        } catch (e: Exception) {
            log.log(
                MacroLogKind.RegisterError,
                "Failed to register alias \"$alias\" for macro \"$target\". The alias will not be available.",
            )
            false
        }
    }

    /** ST #registerMacroEntry：重名 → RegisterWarning（主名/别名两种措辞）后覆盖。 */
    private fun registerMacroEntry(
        name: String,
        definition: MacroDefinition,
        primaryMacroName: String?,
        aliasVisible: Boolean?,
        log: MacroLog,
    ) {
        val nameKey = name.lowercase()
        if (macros.containsKey(nameKey)) {
            val message = if (primaryMacroName != null) {
                "Alias \"$name\" for macro \"$primaryMacroName\" overwrites an existing macro."
            } else {
                "Macro \"$name\" is already registered and will be overwritten."
            }
            log.log(MacroLogKind.RegisterWarning, message)
        }
        val entry = if (primaryMacroName != null) {
            definition.copy(name = name, aliasOf = primaryMacroName, aliasVisible = aliasVisible)
        } else {
            definition
        }
        macros[nameKey] = entry
    }

    /** ST unregisterMacro（空名 throw 'Macro name must be a non-empty string'）。 */
    fun unregisterMacro(name: String): Boolean {
        val trimmed = MacroCoercion.jsTrim(name)
        require(trimmed.isNotEmpty()) { "Macro name must be a non-empty string" }
        return macros.remove(trimmed.lowercase()) != null
    }

    /** ST hasMacro（空名 → false，不抛）。 */
    fun hasMacro(name: String): Boolean {
        val trimmed = MacroCoercion.jsTrim(name)
        if (trimmed.isEmpty()) return false
        return macros.containsKey(trimmed.lowercase())
    }

    /** ST getMacro（空名 → null，不抛）。 */
    fun getMacro(name: String): MacroDefinition? {
        val trimmed = MacroCoercion.jsTrim(name)
        if (trimmed.isEmpty()) return null
        return macros[trimmed.lowercase()]
    }

    /** ST getPrimaryMacro：别名 → 主定义（aliasOf 跟随一跳；主定义已注销 → null，无回退，ST :367）。 */
    fun getPrimaryMacro(name: String): MacroDefinition? {
        val def = getMacro(name) ?: return null
        return if (def.aliasOf != null) getMacro(def.aliasOf) else def
    }

    /**
     * ST executeMacro 全流程（引擎显式入参 —— 解 Engine↔Registry 循环，见方案 §10.4）。
     * defOverride = 动态宏临时定义；查无定义 → throw（resolveMacro 捕获为 InternalError）。
     * arity/type 失败：strictArgs → throw [MacroRuntimeError]（→ RuntimeWarning + 原文保留）；
     * 否则记 RuntimeWarning 后**继续执行**。返回值一律 normalize 为 String。
     */
    fun executeMacro(
        call: MacroInvocation,
        engine: MacroEngine,
        log: MacroLog,
        defOverride: MacroDefinition? = null,
    ): String {
        val def = defOverride ?: getMacro(call.name)
        ?: throw IllegalStateException("Macro \"${call.name}\" is not registered")
        val args = call.args

        if (!isArgsValid(def, args)) {
            val expectedMin = if (def.list != null) def.minArgs + def.list.min else def.minArgs
            val expectedMax = when {
                def.list != null && def.list.max != null -> def.maxArgs + def.list.max
                def.list != null -> null
                else -> def.maxArgs
            }
            val expectation = when {
                expectedMax != null && expectedMax != expectedMin -> "between $expectedMin and $expectedMax"
                expectedMax != null -> "$expectedMin"
                else -> "at least $expectedMin"
            }
            val message = "Macro \"${def.name}\" called with ${args.size} unnamed arguments but expects $expectation."
            if (def.strictArgs) throw MacroRuntimeError(message)
            log.log(MacroLogKind.RuntimeWarning, message)
        }

        val unnamedArgsValues = args.take(minOf(args.size, def.maxArgs))
        val listValues = when {
            def.list == null -> null
            args.size > def.maxArgs -> args.drop(def.maxArgs)
            else -> emptyList()
        }
        validateArgTypes(call, def, unnamedArgsValues, log)

        val executionContext = MacroExecutionContext(
            name = def.name,
            args = args,
            unnamedArgs = unnamedArgsValues,
            list = listValues,
            namedArgs = null, // ST :433 命名参数未实现，契约保真
            flags = call.flags,
            isScoped = call.isScoped,
            raw = call.rawInner,
            rawOriginal = call.rawWithBraces,
            rawArgs = call.rawArgs,
            env = call.env,
            range = call.range,
            globalOffset = call.globalOffset,
            normalize = MacroEngine.Companion::normalizeMacroResult,
            trimContent = { content, trimIndent -> MacroEngine.trimScopedContent(content, trimIndent) },
            resolve = { text, offsetDelta -> engine.evaluate(text, call.env, call.globalOffset + offsetDelta, log) },
            warn = { message -> log.log(MacroLogKind.RuntimeWarning, message) },
        )
        return executionContext.normalize(def.handler(executionContext))
    }

    /** ST isArgsValid：无 list → min≤len≤max；有 list → len≥min+list.min 且 list 段 ≤ list.max（null=∞）。 */
    private fun isArgsValid(def: MacroDefinition, args: List<String>): Boolean {
        val list = def.list
        if (list == null) return args.size >= def.minArgs && args.size <= def.maxArgs
        if (args.size < def.minArgs + list.min) return false
        val listCount = maxOf(0, args.size - def.maxArgs)
        return list.max == null || listCount <= list.max
    }

    /** ST validateArgTypes：逐位类型校验；strict → throw MacroRuntimeError，否则 RuntimeWarning 继续。 */
    private fun validateArgTypes(call: MacroInvocation, def: MacroDefinition, unnamedArgs: List<String>, log: MacroLog) {
        val defs = def.unnamedArgDefs
        if (defs.isEmpty()) return
        val count = minOf(defs.size, unnamedArgs.size)
        for (i in 0 until count) {
            val argDef = defs[i]
            val value = unnamedArgs[i]
            if (argDef.type.isEmpty()) {
                // 定义失配（归一化后不可达，除非手工构造空 type）→ 普通 Error（InternalError 路径）
                throw IllegalStateException("Macro \"${call.name}\" (position ${i + 1}) has invalid definition or type.")
            }
            if (argDef.type.none { isValueOfType(value, it) }) {
                val argName = argDef.name.ifEmpty { "Argument ${i + 1}" }
                val optionalLabel = if (argDef.optional) " (optional)" else ""
                val typeRendered = argDef.type.joinToString(",") { it.stValue } // JS `${array}` = join(",")
                val message = "Macro \"${call.name}\" (position ${i + 1}$optionalLabel) " +
                    "argument \"$argName\" expected type $typeRendered but got value \"$value\"."
                if (def.strictArgs) throw MacroRuntimeError(message)
                log.log(MacroLogKind.RuntimeWarning, message)
            }
        }
    }

    /** ST isValueOfType（对 trim 后的值判定）。 */
    private fun isValueOfType(value: String, type: MacroValueType): Boolean {
        val trimmed = value.trim()
        return when (type) {
            MacroValueType.STRING -> true
            MacroValueType.INTEGER -> INTEGER_REGEX.matches(trimmed)
            MacroValueType.NUMBER -> MacroCoercion.jsToNumber(trimmed).isFinite()
            MacroValueType.BOOLEAN -> MacroCoercion.isTrueBoolean(trimmed) || MacroCoercion.isFalseBoolean(trimmed)
        }
    }

    private companion object {
        val INTEGER_REGEX = Regex("^-?\\d+$")
    }
}

/** ST isIdentifierValid（`//` 注释宏特例 allowComment；MACRO_IDENTIFIER_PATTERN 见 MacroCoercion）。 */
internal fun isIdentifierValid(name: String, allowComment: Boolean = true): Boolean {
    if (MacroCoercion.jsTrim(name).isEmpty()) return false
    if (allowComment && name == "//") return true
    return MacroCoercion.IDENTIFIER_REGEX.matches(name)
}
