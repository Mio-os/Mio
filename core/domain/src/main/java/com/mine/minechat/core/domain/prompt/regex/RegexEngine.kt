package com.mine.minechat.core.domain.prompt.regex

import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScope
import com.mine.minechat.core.model.RegexScript

/**
 * 单条脚本的应用记录（格式 = Python 参照 regex_engine.py run() 的 applied dict，derive 输出消费，
 * 字符串逐字保留）。成功 = {name, ok=true, scope, placement[中文名]}；失败 = {name, ok=false, why}。
 */
data class RegexApplied(
    val name: String,
    val ok: Boolean,
    /** 失败原因：'正则编译失败' / '无匹配' / 异常消息（前两者与 Python 字符串逐字一致）。 */
    val why: String? = null,
    /** 成功时记录：脚本 scope（登记元数据，引擎不按 scope 过滤）。 */
    val scope: RegexScope? = null,
    /** 成功时记录：placement 中文显示名（对照 Python PLACEMENT_NAME，含未命中过滤位的全量列表）。 */
    val placements: List<String> = emptyList(),
)

/** run 结果：新文本 + 每脚本应用记录（对照 Python run() 返回的 (text, applied)）。 */
data class RegexRunResult(val text: String, val applied: List<RegexApplied>)

/**
 * ST 正则引擎 —— 执行语义权威源 = ST 前端源码（最高参照）
 * `extensions/regex/engine.js:391-465 runRegexScript/filterString` + `utils.js:1388-1403
 * regexFromString`；Python 参照（st_pipeline/regex_engine.py）仅提供 applied 记录格式，
 * 执行语义与 JS 前端冲突处一律以 ST 为准（活体探针 design/功能/正则宏求值/mining/
 * probe-regex{,2}.mjs 零手推取证，golden 已按 ST 重录）。
 *
 * 核心语义（ST 行号坐标）：
 * - engine.js:393 守卫链：disabled / findRegex 空 / **文本空** → 脚本 no-op（空文本记 '无匹配' =
 *   净效果等价，derive 记录字节兼容；空 findRegex 亦解析失败 → 记 '正则编译失败'）；
 * - utils.js:1391 解析式 `(\/?)(.+)\1([a-z]*)`（非锚定、`.` 不跨 \n）：斜杠式 `/body/flags`；
 *   无斜杠多行 = 第一行片段（multiline_no_slash_truncates 实证）；斜杠式跨行退化为「首行含壳」
 *   （multiline_slash_mangled 实证：g1 回溯为空、body='/a'）；
 * - utils.js:1394 旗标白名单 `[gmixXsuUAJ]` 且无重复；不合格 → :1395 **整串作字面模式**（含斜杠、
 *   无旗标，flag_literal_fallback 实证）；x/X/U/A/J 过白名单但 JS 无此旗标 → :1399 throw → 编译死
 *   （x_flag_dead 实证）；g→全替换、i/s/m→Java 等价、u→Java 无等价（见偏差）；
 * - engine.js:419 `replace(rx, callback)`：无 g 只换第一个匹配，g → 顺序全替换（原文上扫描、
 *   替换产物不回扫；findAll 空匹配自动前进 1 字符 ≡ JS lastIndex++）；
 * - :421 `{{match}}`(gi) → 字面 '$0'（JS 替换串中 '$0' 非特殊模式 = 字面文本，由 :422 拾取为
 *   args[0] = 整段匹配）；
 * - :422 单遍扫描 `\$(\d+)|\$<([^>]+)>`（cascade_sequential_replace 实证无级联）：$10 整体解析
 *   （dollar10 实证）；数字 → args[num]（:420 args=[whole, g1..gn(未参与=undefined), offset,
 *   input]+含命名组时末位 groups 对象 —— 越界 $n 命中 offset/输入全文/groups 对象 = JS 弱类型
 *   怪癖，offset_quirk=a1c / string_quirk=aabcc / groups_object_quirk=TypeError 活体实证）；
 *   命名 → args.last[name]（:428-429；未声明/未参与/模式无命名组 → falsy → ''）；
 * - :433 falsy（undefined/空串/offset 0）→ ''（unparticipated 实证，Python 保留占位符 = 失真）；
 *   :438 truthy 值一律过 filterString（**含 $0/{{match}} 与命名组**，trim_on_named_and_match_js
 *   = hi|hi 实证；Python「只 trim 数字组」= 参照失真）；
 * - :457-464 filterString：trimStrings 每条目先过 substituteParams（:460 宏折算，
 *   trim_entry_macro_folded_v2=[ab] 实证）再逐条字面删除（:461；空条目 = 恒等）；
 * - :444 每 match 拼装产物整体过 substituteParams（宏求值）—— 本引擎以 [macroEval] 钩子承载：
 *   null = 字面（golden 回放契约；素材零宏命中已扫描实证 → derive/pipeline golden 中性），
 *   生产调用方传 TavernMacroResolver（≡ ST 实时宏上下文）。
 *
 * 不消费的元数据（组装层判定，见 pipeline/PipelineRegexRouting）：markdownOnly/promptOnly、
 * minDepth/maxDepth、substituteRegex（恒按 NONE 字面；三态升级 = 另行任务，裁决 B）。
 *
 * 已知偏差（全部非素材分支，文档化）：
 * - filterString 第三参 characterOverride（:460 name2Override，trim 条目 {{user}} 按消息角色名
 *   覆盖）未实现 —— 本 App 宏上下文无 per-call override 入口；
 * - ST 越界 args 怪癖抛 TypeError 会崩整条渲染链（:375 上游无 catch）；这里被 run() 捕获 →
 *   记 why=异常消息、脚本 no-op、继续下一条；异常消息取活体实证原文（groups 对象为 null 原型，
 *   字符串化抛 "Cannot convert object to primitive value"，非 '[object Object]'）；
 * - JS 'd' 旗标不在白名单 → 恒走字面回退，hasIndices（末位 indices 参数）语义不可达，不建模；
 * - u 旗标无 Java 等价（按 body 原样编译；差异仅转义校验/代理对边界）；Java 转义校验严于 JS
 *   非 u 模式（如 \q：JS 编译通过、Java 抛）→ 归编译失败；
 * - hasNamed 以 NAMED_GROUP_DECL 扫描 body 近似（Java 无命名组枚举 API）—— 只影响越界
 *   $n+3 病理分支；命名组引用本身经 JVM get(name) 异常判定，精确；
 * - 异常分支 why=异常消息，跨语言文案不同，不进 golden。
 */
class RegexEngine {

    /**
     * 对 [text] 依次跑 [scripts]。[placements]=只跑生效位置与之有交集的脚本（世界书条目传
     * [RegexPlacement.WORLD_INFO]）；[onlyNames]=只跑名单内脚本；两者 null/空 = 不过滤。
     * [macroEval] = ST :444/:460 substituteParams 钩子（null = 字面，golden 回放契约）。
     */
    fun run(
        text: String,
        scripts: List<RegexScript>,
        placements: List<RegexPlacement>? = null,
        onlyNames: List<String>? = null,
        macroEval: ((String) -> String)? = null,
    ): RegexRunResult {
        val applied = mutableListOf<RegexApplied>()
        var current = text
        for (s in scripts) {
            if (s.disabled) continue
            if (!placements.isNullOrEmpty() && s.placement.none { it in placements }) continue
            if (!onlyNames.isNullOrEmpty() && s.name !in onlyNames) continue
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
            val after: String
            try {
                after = applyMatches(current, compiled, s, macroEval)
            } catch (e: Exception) {
                applied += RegexApplied(s.name, ok = false, why = e.message ?: e.toString())
                continue
            }
            current = after
            applied += if (current != before) {
                RegexApplied(
                    name = s.name, ok = true, scope = s.scope,
                    placements = s.placement.map { PLACEMENT_NAME.getValue(it) },
                )
            } else {
                RegexApplied(s.name, ok = false, why = WHY_NO_MATCH)
            }
        }
        return RegexRunResult(current, applied)
    }

    /**
     * utils.js:1388-1403 regexFromString 逐字复刻（probe-regex2 活体实证）：
     * :1391 解析式无匹配（空串/纯换行等）→ JS 端 m[3] 取属性抛 TypeError → catch → undefined →
     * 编译失败；:1394 旗标非空且（含重复字符或白名单外字符）→ :1395 RegExp(input) 整串字面模式；
     * :1399 new RegExp(body, flags)：x/X/U/A/J → JS 必抛 → 编译失败；i→CASE_INSENSITIVE+
     * UNICODE_CASE（对齐 JS Unicode 大小写折叠）、s→DOTALL、m→MULTILINE、g→[Compiled.global]、
     * u→Java 无等价不映射。
     */
    private fun parsePattern(pat: String): Compiled? {
        val m = PARSE_FORM.find(pat) ?: return null
        val flags = m.groupValues[3]
        if (flags.isNotEmpty() && !FLAGS_VALID.matches(flags)) {
            // :1395 整串作字面模式（含斜杠）、无旗标（flag_literal_fallback / dup / uppercase / v 实证）
            return runCatching {
                Compiled(Regex(pat), global = false, hasNamed = NAMED_GROUP_DECL.containsMatchIn(pat))
            }.getOrNull()
        }
        if (flags.any { it in JS_MISSING_FLAGS }) return null // JS new RegExp 必抛 → :414 no-op
        val body = m.groupValues[2]
        val inline = buildString {
            if ('i' in flags) append("iu")
            if ('s' in flags) append('s')
            if ('m' in flags) append('m')
        }
        return runCatching {
            Compiled(
                rx = Regex(if (inline.isEmpty()) body else "(?$inline)$body"),
                global = 'g' in flags,
                hasNamed = NAMED_GROUP_DECL.containsMatchIn(body),
            )
        }.getOrNull()
    }

    /** 编译产物：正则 + g 旗标（全替换）+ 模式是否含命名组（决定 JS [...arguments] 是否末位带 groups 对象）。 */
    private data class Compiled(val rx: Regex, val global: Boolean, val hasNamed: Boolean)

    /**
     * :419 `replace(rx, callback)` 等价：无 g 只换第一个匹配，有 g 顺序替换全部（在原文上扫描、
     * 替换产物不回扫；findAll 对空匹配自动前进 1 字符 ≡ JS lastIndex++）。均手工拼接前后段
     * （不走 Java 替换串语义 —— 组值/回调产物中的 `$` 必须字面插入，group_value_with_dollar_literal
     * 与 dollar_ampersand_stays_literal 实证）。
     */
    private fun applyMatches(text: String, c: Compiled, s: RegexScript, macroEval: ((String) -> String)?): String {
        if (!c.global) {
            val m = c.rx.find(text) ?: return text
            val rep = buildReplacement(s, m, text, c, macroEval)
            return text.substring(0, m.range.first) + rep + text.substring(m.range.last + 1)
        }
        val sb = StringBuilder()
        var last = 0
        for (m in c.rx.findAll(text)) {
            sb.append(text, last, m.range.first)
            sb.append(buildReplacement(s, m, text, c, macroEval))
            last = m.range.last + 1
        }
        return sb.append(text, last, text.length).toString()
    }

    /**
     * :420-444 替换回调逐字复刻：:421 {{match}}(gi) → 字面 '$0'；:422 GROUP_REF 单遍扫描
     * （数字 → args[num]，$10 整体解析、超界/巨数 → undefined；命名 → args.last[name]，
     * JVM 对未声明名 get(name) 抛 IllegalArgumentException ≡ JS undefined → falsy）；
     * :433 falsy → ''；:438 truthy → [jsTruthy]/filterString；:444 拼装产物整体过 [macroEval]。
     */
    private fun buildReplacement(
        s: RegexScript, m: MatchResult, input: String, c: Compiled, macroEval: ((String) -> String)?,
    ): String {
        val template = s.replaceString.replace(MATCH_PH, DOLLAR_ZERO, ignoreCase = true) // :421
        val args = buildArgs(m, input, c.hasNamed) // :420
        val out = StringBuilder()
        var last = 0
        for (ref in GROUP_REF.findAll(template)) { // :422 单遍、无级联
            out.append(template, last, ref.range.first)
            val num = ref.groups[1]?.value
            val value: Any? = if (num != null) {
                args.getOrNull(num.toIntOrNull() ?: -1) // JS Number(巨数) → args[1e20] = undefined
            } else {
                // :426-429 groups=args.last；模式无命名组时 last=输入串（typeof≠object → false）、
                // 未声明名 → undefined，两分支在 JVM 均为 get(name) 抛 IAE / 返 null → ''
                runCatching { (m.groups as? MatchNamedGroupCollection)?.get(ref.groups[2]!!.value)?.value }
                    .getOrNull()
            }
            out.append(jsTruthy(value, s.trimStrings, macroEval)) // :433-438
            last = ref.range.last + 1
        }
        out.append(template, last, template.length)
        val assembled = out.toString()
        return macroEval?.invoke(assembled) ?: assembled // :444
    }

    /**
     * :420 `args=[...arguments]` 等价：[whole, g1..gn(未参与=null≡undefined), offset, input]；
     * 含命名组时 JS 追加 groups 对象恒居末位（named_without_d_flag 对照组实证命名引用正常）。
     */
    private fun buildArgs(m: MatchResult, input: String, hasNamed: Boolean): List<Any?> {
        val args = ArrayList<Any?>(m.groupValues.size + 3)
        args += m.value
        for (i in 1 until m.groupValues.size) args += m.groups[i]?.value
        args += m.range.first
        args += input
        if (hasNamed) args += GROUPS_OBJ
        return args
    }

    /**
     * :433 JS falsy 判定 + :438 filterString 分派（probe-regex2 越界三态活体实证）：
     * null/undefined、''、offset 0 → ''；String → filterString；Int(offset)>0 → JS 弱类型：
     * trims 空 = 数字字面插入（offset_quirk=a1c），非空 = Number 无 replaceAll → TypeError
     * （offset_with_trim_throws）；groups 对象 → null 原型字符串化抛 TypeError
     * （groups_object_quirk）。TypeError 由 run() 捕获 → 脚本 no-op + why 记录（偏差见类 KDoc）。
     */
    private fun jsTruthy(v: Any?, trims: List<String>, macroEval: ((String) -> String)?): String = when {
        v == null -> ""
        v is String -> if (v.isEmpty()) "" else filterString(v, trims, macroEval)
        v is Int -> if (v == 0) "" else {
            if (trims.isEmpty()) v.toString() else throw IllegalStateException(ERR_NOT_A_FUNCTION)
        }
        else -> throw IllegalStateException(if (trims.isEmpty()) ERR_TO_PRIMITIVE else ERR_NOT_A_FUNCTION)
    }

    /**
     * :457-464 filterString 逐字复刻：每条目先过 substituteParams（:460，[macroEval] 钩子，
     * null=字面）再 replaceAll 字面删除（:461，String.replace 字面语义等价；空条目 = 恒等 ≡ JS
     * replaceAll('','')）。偏差：第三参 characterOverride → name2Override 未实现（见类 KDoc）。
     */
    private fun filterString(raw: String, trims: List<String>, macroEval: ((String) -> String)?): String {
        var out = raw
        for (t in trims) out = out.replace(macroEval?.invoke(t) ?: t, "")
        return out
    }

    companion object {
        /** 与 Python why='正则编译失败' 逐字一致（derive 输出消费）。 */
        const val WHY_COMPILE_FAIL = "正则编译失败"

        /** 与 Python why='无匹配' 逐字一致。 */
        const val WHY_NO_MATCH = "无匹配"

        /** Python PLACEMENT_NAME（0=已废弃 MD_DISPLAY 不建模）。 */
        val PLACEMENT_NAME = mapOf(
            RegexPlacement.USER_INPUT to "用户输入",
            RegexPlacement.AI_OUTPUT to "AI输出",
            RegexPlacement.SLASH to "斜杠命令",
            RegexPlacement.WORLD_INFO to "世界书",
            RegexPlacement.REASONING to "推理块",
        )

        /** utils.js:1391 解析式逐字移植（非锚定、`.` 不跨 \n、\1 回引用；JS /i ≡ [a-zA-Z]）。 */
        private val PARSE_FORM = Regex("""(\/?)(.+)\1([a-zA-Z]*)""")

        /** utils.js:1394 旗标白名单：`[gmixXsuUAJ]` 且无重复字符（逐字移植，含负向先行）。 */
        private val FLAGS_VALID = Regex("""^(?!.*?(.).*?\1)[gmixXsuUAJ]+$""")

        /** 过白名单但 JS RegExp 无此旗标 → new RegExp 必抛 → 编译死（utils.js:1399 → :1400 catch）。 */
        private const val JS_MISSING_FLAGS = "xXUAJ"

        /** engine.js:421 {{match}} 占位符 → '$0'（gi；字面替换，'$0' 为字面文本非组引用）。 */
        private const val MATCH_PH = "{{match}}"
        private const val DOLLAR_ZERO = "$0"

        /** engine.js:422 组引用扫描式（逐字移植：单遍、`\d+` 贪婪 = $10 整体解析）。 */
        private val GROUP_REF = Regex("""\$(\d+)|\$<([^>]+)>""")

        /** [...arguments] 末位 groups 对象哨兵（JS null 原型对象，字符串化即抛 TypeError）。 */
        private val GROUPS_OBJ = Any()

        /** 活体实证 TypeError 消息原文（probe-regex2：groups_object_quirk / offset_with_trim_throws）。 */
        private const val ERR_TO_PRIMITIVE = "Cannot convert object to primitive value"
        private const val ERR_NOT_A_FUNCTION = "finalString.replaceAll is not a function"

        /** 命名组声明扫描（hasNamed 近似，见类 KDoc 偏差；Java 命名规则：字母开头、无下划线）。 */
        private val NAMED_GROUP_DECL = Regex("""\(\?<([a-zA-Z][a-zA-Z0-9]*)>""")
    }
}
