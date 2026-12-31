package com.mine.mio.core.domain.prompt.regex

import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.RegexScope
import com.mine.mio.core.model.RegexScript
import java.util.regex.PatternSyntaxException

// 单条脚本的应用记录：成功记 scope/placement 中文名，失败记 why（格式对齐 Python 参照，derive 输出消费）。
data class RegexApplied(
    val name: String,
    val ok: Boolean,
    // 失败原因：'正则编译失败' / '无匹配' / 异常消息（前两者与 Python 逐字一致）。
    val why: String? = null,
    // 成功时记录：脚本 scope（登记元数据，引擎不按 scope 过滤）。
    val scope: RegexScope? = null,
    // 成功时记录：placement 中文显示名（对照 Python PLACEMENT_NAME）。
    val placements: List<String> = emptyList(),
)

// run 结果：新文本 + 每脚本应用记录；degraded = 本次 run 是否因预算降级（仅传 RegexRunBudget 时可为 true）。
data class RegexRunResult(
    val text: String,
    val applied: List<RegexApplied>,
    val degraded: Boolean = false,
)

// ST 正则引擎：执行语义以 ST 前端 engine.js runRegexScript/filterString + utils.js regexFromString 为权威源逐字对拍。
// 元数据过滤归 PipelineRegexRouting；替换机件在 RegexReplacement.kt，编译缓存在 RegexPatternCache，预算见 RegexRunBudget。
class RegexEngine {

    // 对 text 依次跑 scripts；placements/onlyNames 过滤，macroEval = ST substituteParams 钩子（null = 字面），budget = 显示通道预算（null = 行为不变）。
    fun run(
        text: String,
        scripts: List<RegexScript>,
        placements: List<RegexPlacement>? = null,
        onlyNames: List<String>? = null,
        macroEval: ((String) -> String)? = null,
        budget: RegexRunBudget? = null,
    ): RegexRunResult {
        val applied = mutableListOf<RegexApplied>()
        var current = text
        val gate = budget?.let { RegexBudgetGate(it) }
        for (s in scripts) {
            if (s.disabled) continue
            if (!placements.isNullOrEmpty() && s.placement.none { it in placements }) continue
            if (!onlyNames.isNullOrEmpty() && s.name !in onlyNames) continue
            // 预算检查点（脚本粒度之间）：输入超长/累计超时/命中慢名单 → 记一笔后停止，保留已得产物
            gate?.stopReason(current, s)?.let { why ->
                applied += RegexApplied(s.name, ok = false, why = why)
                break
            }
            // ST :393 — !findRegex / !rawString → no-op。空 findRegex 亦过不了解析（. + 需 ≥1 字符）
            // → 归 '正则编译失败'；空文本记 '无匹配'（净效果 = 文本不变，derive 记录字节兼容）
            val compiled = if (current.isEmpty()) null else parsePattern(s.findRegex)
            if (compiled == null) {
                applied += RegexApplied(
                    name = s.name, ok = false,
                    why = if (current.isEmpty()) WHY_NO_MATCH else WHY_COMPILE_FAIL,
                )
                continue
            }
            val before = current
            val scriptStart = if (gate == null) 0L else System.nanoTime()
            val after: String
            try {
                after = applyMatches(current, compiled, s, macroEval, maxOutputChars = budget?.maxOutputChars)
            } catch (_: RegexOutputLimitException) {
                gate?.markOutputDegraded()
                applied += RegexApplied(s.name, ok = false, why = WHY_BUDGET_OUTPUT)
                continue
            } catch (e: Exception) {
                applied += RegexApplied(s.name, ok = false, why = e.message ?: e.toString())
                continue
            }
            // 产物闸门（D3 修订）：只拦失控产物（绝对长度超限），不拦合法膨胀——该条作废、产物不回写、继续下一条
            if (gate != null && gate.outputTooLarge(after)) {
                applied += RegexApplied(s.name, ok = false, why = WHY_BUDGET_OUTPUT)
                continue
            }
            current = after
            gate?.onScriptDone(s, scriptStart)
            applied += if (current != before) {
                RegexApplied(
                    name = s.name, ok = true, scope = s.scope,
                    placements = s.placement.map { PLACEMENT_NAME.getValue(it) },
                )
            } else {
                RegexApplied(s.name, ok = false, why = WHY_NO_MATCH)
            }
        }
        return RegexRunResult(current, applied, degraded = gate?.degraded == true)
    }

    // utils.js regexFromString 逐字复刻：解析式无匹配 / 旗标不合格 → 整串字面模式；JS 缺失旗标 → 编译失败。
    private fun parsePattern(pat: String): CompiledRegex? {
        RegexPatternCache.get(pat)?.let { return it }
        val m = PARSE_FORM.find(pat) ?: return null
        val flags = m.groupValues[3]
        if (flags.isNotEmpty() && !FLAGS_VALID.matches(flags)) {
            // :1395 整串作字面模式（含斜杠）、无旗标（flag_literal_fallback / dup / uppercase / v 实证）
            return cacheCompiled(
                pat,
                runCatching {
                    CompiledRegex(Regex(pat), global = false, hasNamed = NAMED_GROUP_DECL.containsMatchIn(pat))
                }.getOrNull(),
            )
        }
        if (flags.any { it in JS_MISSING_FLAGS }) return null // JS new RegExp 必抛 → :414 no-op
        val body = m.groupValues[2]
        val inline = buildString {
            if ('i' in flags) append("iu")
            if ('s' in flags) append('s')
            if ('m' in flags) append('m')
        }
        return cacheCompiled(
            pat,
            runCatching {
                CompiledRegex(
                    rx = Regex(if (inline.isEmpty()) body else "(?$inline)$body"),
                    global = 'g' in flags,
                    hasNamed = NAMED_GROUP_DECL.containsMatchIn(body),
                )
            }.getOrNull(),
        )
    }

    // 编译产物入 RegexPatternCache 后回传（null = 编译死，不入缓存）。
    private fun cacheCompiled(pat: String, compiled: CompiledRegex?): CompiledRegex? {
        compiled?.let { RegexPatternCache.put(pat, it) }
        return compiled
    }

    companion object {
        // 与 Python why='正则编译失败' 逐字一致（derive 输出消费）。
        const val WHY_COMPILE_FAIL = "正则编译失败"

        // 与 Python why='无匹配' 逐字一致。
        const val WHY_NO_MATCH = "无匹配"

        val PLACEMENT_NAME = mapOf(
            RegexPlacement.USER_INPUT to "用户输入",
            RegexPlacement.AI_OUTPUT to "AI输出",
            RegexPlacement.REASONING to "推理块",
        )

        // utils.js:1391 解析式逐字移植（非锚定、`.` 不跨 \n、\1 回引用）。
        private val PARSE_FORM = Regex("""(\/?)(.+)\1([a-zA-Z]*)""")

        // utils.js:1394 旗标白名单：`[gmixXsuUAJ]` 且无重复字符（逐字移植）。
        private val FLAGS_VALID = Regex("""^(?!.*?(.).*?\1)[gmixXsuUAJ]+$""")

        // 过白名单但 JS RegExp 无此旗标 → new RegExp 必抛 → 编译死。
        private const val JS_MISSING_FLAGS = "xXUAJ"

        // 命名组声明扫描（hasNamed 近似；Java 命名规则：字母开头、无下划线）。
        private val NAMED_GROUP_DECL = Regex("""\(\?<([a-zA-Z][a-zA-Z0-9]*)>""")

        private const val VALID_REGEX_FLAGS = "gimsu"

        // 校验显示正则表达式合法性（与 Rust `mio_prompt::validate_regex_pattern` 同口径，支持裸模式与 `/pattern/flags`）。
        // 合法返回 null；非法返回人类可读中文错误文案。
        fun validatePattern(pat: String): String? {
            if (pat.isBlank()) return "查找正则不能为空"
            val slashSpec = parseSlashRegexSpec(pat)
            if (slashSpec != null) {
                val (body, flags) = slashSpec
                if (body.isEmpty()) return "正则表达式内容不能为空"
                val seen = hashSetOf<Char>()
                for (ch in flags) {
                    if (ch !in VALID_REGEX_FLAGS || ch in JS_MISSING_FLAGS) {
                        return "正则修饰符无效：不支持的标志「$ch」（仅支持 g、i、m、s、u）"
                    }
                    if (!seen.add(ch)) {
                        return "正则修饰符无效：重复标志「$ch」"
                    }
                }
                val inline = buildString {
                    if ('i' in flags) append("iu")
                    if ('s' in flags) append('s')
                    if ('m' in flags) append('m')
                }
                val finalPat = if (inline.isEmpty()) body else "(?$inline)$body"
                return compileRegexOrError(finalPat)
            }
            return compileRegexOrError(pat)
        }

        private fun parseSlashRegexSpec(pat: String): Pair<String, String>? {
            if (!pat.startsWith('/')) return null
            val rest = pat.substring(1)
            val lastSlash = rest.lastIndexOf('/')
            if (lastSlash < 0) return null
            val flags = rest.substring(lastSlash + 1)
            if (!flags.all { it in 'a'..'z' || it in 'A'..'Z' }) return null
            return rest.substring(0, lastSlash) to flags
        }

        private fun compileRegexOrError(pattern: String): String? = try {
            Regex(pattern)
            null
        } catch (e: PatternSyntaxException) {
            "正则表达式语法错误：${e.description ?: e.message}"
        }
    }
}