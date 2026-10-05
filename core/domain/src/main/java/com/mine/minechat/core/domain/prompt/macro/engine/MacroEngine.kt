package com.mine.minechat.core.domain.prompt.macro.engine

/**
 * 宏引擎门面 —— ST `MacroEngine.js` 移植（方案 §10.3）。
 *
 * 结构差异（均记录于方案）：
 * - ST 为全局单例 + 可增删的前后处理器列表；MineChat 为**实例类**（持注入的 [MacroRegistry]，
 *   测试隔离 + 阶段 6 门面装配），核心处理器固化为私有管线（add/removeProcessor API 无消费者，
 *   不移植 —— 禁冗余）；
 * - `Object.freeze({...env})` 浅拷贝冻结不移植（Kotlin val 不可变即等价）；
 * - normalizeMacroResult 的 Date→toISOString 与 JSON.stringify try/catch 分支不移植：本引擎
 *   handler 值域 String|Double|Boolean|List|Map|null（时间宏直接返回格式化字符串，
 *   jsonStringify 对该值域无环不抛）；
 * - resolveMacro 的 number/boolean 动态宏 warning 分支在 sealed 值域下不可达，不移植。
 */
class MacroEngine(val registry: MacroRegistry) {

    /**
     * ST evaluate：空输入 → ''；前处理 → 解析（lexing/parsing 错误各记一条 SyntaxWarning 后继续）→
     * document 无效 → GeneralError + 返回**原始 input**（非 preProcessed）→ 派发求值（任何异常 →
     * GeneralError + 返回 input）→ 后处理。
     * [contextOffset] = 顶层原文基准偏移（handler resolve() 嵌套求值时传递，{{pick}} 全局播种用）。
     */
    fun evaluate(input: String, env: MacroEnv, contextOffset: Int = 0, log: MacroLog = SilentMacroLog): String {
        if (input.isEmpty()) return ""
        val preProcessed = runPreProcessors(input)
        val parsed = MacroParser.parseDocument(preProcessed)
        if (parsed.lexingErrors.isNotEmpty()) {
            log.log(MacroLogKind.SyntaxWarning, "Lexing errors detected")
        }
        if (parsed.parserErrors.isNotEmpty()) {
            log.log(MacroLogKind.SyntaxWarning, "Parsing errors detected")
        }
        val document = parsed.document
        if (document == null) {
            log.log(MacroLogKind.GeneralError, "Macro parser produced an invalid CST. Returning original input.")
            return input
        }
        val evaluated = try {
            evaluateDocument(EvaluationContext(preProcessed, contextOffset, env, registry, log, this), document)
        } catch (_: Exception) {
            log.log(MacroLogKind.GeneralError, "Macro evaluation failed. Returning original input.")
            return input
        }
        return runPostProcessors(evaluated)
    }

    /**
     * ST #resolveMacro：raw = `{{rawInner}}`（嵌套已求值的内文回装）；空名 → raw；
     * 动态宏（lowercase 查 [MacroEnv.dynamicMacros]）→ 临时 defOverride（三形态见 [DynamicMacroValue]，
     * options.handler 缺失 → 'not defined correctly' warning，构建失败 → invalid options warning）；
     * 非动态且未注册 → raw（原文保留）；执行成功 → postProcess（其抛错 → InternalError + 用原结果）；
     * [MacroRuntimeError] → RuntimeWarning(message) + raw；其他异常 → InternalError + raw。
     */
    internal fun resolveMacro(call: MacroInvocation, log: MacroLog): String {
        val name = call.name
        val env = call.env
        val raw = "{{${call.rawInner}}}"
        if (name.isEmpty()) return raw

        var defOverride: MacroDefinition? = null
        when (val impl = env.dynamicMacros[name.lowercase()]) {
            is DynamicMacroOptionsValue -> {
                if (impl.options.handler != null) {
                    try {
                        defOverride = buildMacroDefFromOptions(name, impl.options)
                    } catch (e: Exception) {
                        log.log(MacroLogKind.RuntimeWarning, "Dynamic macro \"$name\" has invalid options: ${e.message}")
                    }
                } else {
                    // ST looksLikeOptions=false 且 typeof 'object' → 'not defined correctly' 分支
                    log.log(
                        MacroLogKind.RuntimeWarning,
                        "Dynamic macro \"$name\" is not defined correctly (must be string, a handler function, " +
                            "or a macro def options object with handler property).",
                    )
                }
            }
            is DynamicMacroStringValue ->
                defOverride = buildMacroDefFromOptions(name, MacroDefinitionOptions(handler = { impl.value }))
            is DynamicMacroHandlerValue ->
                defOverride = buildMacroDefFromOptions(name, MacroDefinitionOptions(handler = impl.handler))
            null -> Unit
        }

        if (defOverride == null && !registry.hasMacro(name)) {
            return raw // 未注册宏：保留宏语法原文（rawInner 内嵌套宏已求值）
        }

        return try {
            val result = registry.executeMacro(call, this, log, defOverride)
            try {
                env.functions.postProcess(result)
            } catch (_: Exception) {
                log.log(MacroLogKind.InternalError, "Macro \"$name\" postProcess function failed.")
                result
            }
        } catch (e: MacroRuntimeError) {
            log.log(MacroLogKind.RuntimeWarning, e.message ?: "Macro \"$name\" execution failed.")
            raw
        } catch (_: Exception) {
            log.log(MacroLogKind.InternalError, "Macro \"$name\" internal execution error.")
            raw
        }
    }

    /** ST 核心前处理器（p10 legacy-time-syntax → p20 legacy-markers，固定优先级序；env 入参核心件不消费）。 */
    private fun runPreProcessors(text: String): String {
        var result = LEGACY_TIME_REGEX.replace(text) { match -> "{{time::${match.groupValues[1]}}}" }
        result = USER_MARKER_REGEX.replace(result, "{{user}}")
        result = BOT_MARKER_REGEX.replace(result, "{{char}}")
        result = CHAR_MARKER_REGEX.replace(result, "{{char}}")
        result = GROUP_MARKER_REGEX.replace(result, "{{group}}")
        result = CHARIFNOTGROUP_MARKER_REGEX.replace(result, "{{charIfNotGroup}}")
        return result
    }

    /** ST 核心后处理器（p10 unescape-braces → p20 legacy-trim → p30 cleanup-else-marker）。 */
    private fun runPostProcessors(text: String): String {
        var result = ESCAPED_BRACE_REGEX.replace(text, "$1")
        result = removeLegacyTrim(result)
        return result.replace(ELSE_MARKER, "")
    }

    companion object {
        /** ST core-macros.js ELSE_MARKER：U+0000 + U+001F + "ELSE" + U+001F + U+0000（控制字符哨兵，正常文本不出现）。 */
        internal val ELSE_MARKER: String = "" + 0.toChar() + 31.toChar() + "ELSE" + 31.toChar() + 0.toChar()

        private val LEGACY_TIME_REGEX = Regex("\\{\\{time_(UTC[+-]\\d+)\\}\\}", RegexOption.IGNORE_CASE)
        private val USER_MARKER_REGEX = Regex("<USER>", RegexOption.IGNORE_CASE)
        private val BOT_MARKER_REGEX = Regex("<BOT>", RegexOption.IGNORE_CASE)
        private val CHAR_MARKER_REGEX = Regex("<CHAR>", RegexOption.IGNORE_CASE)
        private val GROUP_MARKER_REGEX = Regex("<GROUP>", RegexOption.IGNORE_CASE)
        private val CHARIFNOTGROUP_MARKER_REGEX = Regex("<CHARIFNOTGROUP>", RegexOption.IGNORE_CASE)
        private val ESCAPED_BRACE_REGEX = Regex("\\\\([{}])")

        /** legacy-trim 的 `{{trim}}` 针（大小写不敏感查找用，对照 ST 正则 `i` 旗）。 */
        private const val TRIM_NEEDLE = "{{trim}}"

        /**
         * ST POST legacy-trim 正则（`(?:\r?\n)*{{trim}}(?:\r?\n)*`，gi 旗）的**手写迭代等价**
         * （SOE 移植修复）：java.util.regex 对量词组 `(?:\r?\n)*` 每消费一行递归加深一层栈帧
         * ——数千连续换行（模型退化输出的现实形态）即溢默认栈，且贪婪组先行吞游程、
         * **无需 `{{trim}}` 在案**也会触发；V8/Irregexp 对同型编译为迭代，ST 原版无此问题。
         * 语义与 Matcher.replace 逐字节一致：从左到右不重叠；命中大小写不敏感 `{{trim}}` 后向
         * 两侧吞紧邻的**完整换行游程**（`\n` 或 `\r\n`；后不跟 `\n` 的裸 `\r` 不属游程）；
         * 游程扩展以下一个匹配起点（上次匹配结束位）为左界。
         */
        private fun removeLegacyTrim(text: String): String {
            if (!text.contains(TRIM_NEEDLE, ignoreCase = true)) return text
            val sb = StringBuilder(text.length)
            var i = 0
            while (i < text.length) {
                val j = text.indexOf(TRIM_NEEDLE, startIndex = i, ignoreCase = true)
                if (j < 0) {
                    sb.append(text, i, text.length)
                    break
                }
                // 后向：text[i..j) 内完整换行单元（\n 或 \r\n）的极大后缀
                var s = j
                while (s > i && text[s - 1] == '\n') {
                    s--
                    if (s > i && text[s - 1] == '\r') s--
                }
                // 前向：完整换行游程的极大前缀
                var e = j + TRIM_NEEDLE.length
                while (e < text.length) {
                    when {
                        text[e] == '\n' -> e++
                        text[e] == '\r' && e + 1 < text.length && text[e + 1] == '\n' -> e += 2
                        else -> break
                    }
                }
                sb.append(text, i, s)
                i = e
            }
            return sb.toString()
        }

        /** ST normalizeMacroResult（裁剪分支见文件头）：null→''；List/Map→JSON.stringify；其余 String(value)。 */
        internal fun normalizeMacroResult(value: Any?): String = when {
            value == null -> ""
            value is List<*> || value is Map<*, *> -> MacroCoercion.jsonStringify(value)
            else -> MacroCoercion.jsStringOf(value)
        }

        /**
         * ST trimScopedContent：空 → ''；!trimIndent → 纯 trim；否则**先** split('\n')，
         * 取首个非空行（jsTrim ≠ ''）的 `[ \t]*` 前导长为基准缩进，0 → 纯 trim；
         * 逐行缩进 ≥ 基准 → substring(基准)，不足 → jsTrimStart；join('\n') 后 jsTrim。
         * 一律 [MacroCoercion.jsTrim]/jsTrimStart（JS trim 含 NBSP/BOM，Kotlin 默认不含）。
         */
        internal fun trimScopedContent(content: String, trimIndent: Boolean = true): String {
            if (content.isEmpty()) return ""
            if (!trimIndent) return MacroCoercion.jsTrim(content)
            val lines = content.split("\n")
            var baseIndent = 0
            for (line in lines) {
                if (MacroCoercion.jsTrim(line).isNotEmpty()) {
                    baseIndent = leadingIndentLength(line)
                    break
                }
            }
            if (baseIndent == 0) return MacroCoercion.jsTrim(content)
            val dedented = lines.joinToString("\n") { line ->
                if (leadingIndentLength(line) >= baseIndent) line.substring(baseIndent)
                else MacroCoercion.jsTrimStart(line)
            }
            return MacroCoercion.jsTrim(dedented)
        }

        private fun leadingIndentLength(line: String): Int {
            var i = 0
            while (i < line.length && (line[i] == ' ' || line[i] == '\t')) i++
            return i
        }
    }
}
