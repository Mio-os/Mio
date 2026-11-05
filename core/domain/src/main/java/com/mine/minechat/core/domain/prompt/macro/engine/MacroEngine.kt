package com.mine.minechat.core.domain.prompt.macro.engine

// 宏引擎门面：ST MacroEngine.js 移植；实例类持注入的 MacroRegistry，前后处理器固化为私有管线。
class MacroEngine(val registry: MacroRegistry) {

    // ST evaluate：前处理 → 解析 → 派发求值 → 后处理；解析/求值失败记日志并返回原始 input。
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

    // ST resolveMacro：解析单个宏调用；动态宏优先构建临时定义，未注册宏保留原文。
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

    // ST 核心前处理器（legacy-time-syntax → legacy-markers，固定优先级序）。
    private fun runPreProcessors(text: String): String {
        var result = LEGACY_TIME_REGEX.replace(text) { match -> "{{time::${match.groupValues[1]}}}" }
        result = USER_MARKER_REGEX.replace(result, "{{user}}")
        result = BOT_MARKER_REGEX.replace(result, "{{char}}")
        result = CHAR_MARKER_REGEX.replace(result, "{{char}}")
        result = GROUP_MARKER_REGEX.replace(result, "{{group}}")
        result = CHARIFNOTGROUP_MARKER_REGEX.replace(result, "{{charIfNotGroup}}")
        return result
    }

    // ST 核心后处理器（unescape-braces → legacy-trim → cleanup-else-marker）。
    private fun runPostProcessors(text: String): String {
        var result = ESCAPED_BRACE_REGEX.replace(text, "$1")
        result = removeLegacyTrim(result)
        return result.replace(ELSE_MARKER, "")
    }

    companion object {
        // ST core-macros.js ELSE_MARKER：控制字符哨兵（正常文本不出现）。
        internal val ELSE_MARKER: String = "" + 0.toChar() + 31.toChar() + "ELSE" + 31.toChar() + 0.toChar()

        private val LEGACY_TIME_REGEX = Regex("\\{\\{time_(UTC[+-]\\d+)\\}\\}", RegexOption.IGNORE_CASE)
        private val USER_MARKER_REGEX = Regex("<USER>", RegexOption.IGNORE_CASE)
        private val BOT_MARKER_REGEX = Regex("<BOT>", RegexOption.IGNORE_CASE)
        private val CHAR_MARKER_REGEX = Regex("<CHAR>", RegexOption.IGNORE_CASE)
        private val GROUP_MARKER_REGEX = Regex("<GROUP>", RegexOption.IGNORE_CASE)
        private val CHARIFNOTGROUP_MARKER_REGEX = Regex("<CHARIFNOTGROUP>", RegexOption.IGNORE_CASE)
        private val ESCAPED_BRACE_REGEX = Regex("\\\\([{}])")

        // legacy-trim 的 `{{trim}}` 针（大小写不敏感查找用）。
        private const val TRIM_NEEDLE = "{{trim}}"

        // ST legacy-trim 正则的手写迭代等价（java.util.regex 量词组递归爆栈，SOE 移植修复）。
        // 语义与 Matcher.replace 一致：命中 {{trim}} 后吞两侧紧邻的完整换行游程。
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

        // ST normalizeMacroResult：null→''；List/Map→JSON；其余 String(value)。
        internal fun normalizeMacroResult(value: Any?): String = when {
            value == null -> ""
            value is List<*> || value is Map<*, *> -> MacroCoercion.jsonStringify(value)
            else -> MacroCoercion.jsStringOf(value)
        }

        // ST trimScopedContent：按首个非空行的前导缩进为基准去缩进，再整体 trim。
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
