package com.mine.minechat.core.domain.prompt.regex

import com.mine.minechat.core.model.RegexScript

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

/**
 * engine.js:419 `replace(rx, callback)` 等价：无 g 只换第一个匹配，有 g 顺序替换全部（在原文上扫描、
 * 替换产物不回扫；findAll 对空匹配自动前进 1 字符 ≡ JS lastIndex++）。均手工拼接前后段
 * （不走 Java 替换串语义 —— 组值/回调产物中的 `$` 必须字面插入，group_value_with_dollar_literal
 * 与 dollar_ampersand_stays_literal 实证）。
 *
 * 2026-10-08 自 [RegexEngine] 原样迁出（显示换肤通道 v2 配套拆文件，守单文件 300 行门；
 * 语义逐字未动）。
 */
internal fun applyMatches(
    text: String,
    c: CompiledRegex,
    s: RegexScript,
    macroEval: ((String) -> String)?,
): String {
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
    s: RegexScript, m: MatchResult, input: String, c: CompiledRegex, macroEval: ((String) -> String)?,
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
 * （groups_object_quirk）。TypeError 由 [RegexEngine.run] 捕获 → 脚本 no-op + why 记录
 * （偏差见类 KDoc）。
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
 * replaceAll('','')）。偏差：第三参 characterOverride → name2Override 未实现（见 [RegexEngine] 类 KDoc）。
 */
private fun filterString(raw: String, trims: List<String>, macroEval: ((String) -> String)?): String {
    var out = raw
    for (t in trims) out = out.replace(macroEval?.invoke(t) ?: t, "")
    return out
}