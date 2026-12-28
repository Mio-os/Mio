package com.mine.mio.core.domain.prompt.regex

import com.mine.mio.core.model.RegexScript

// engine.js:421 {{match}} 占位符 → '$0'（gi；字面替换，'$0' 为字面文本非组引用）
private const val MATCH_PH = "{{match}}"
private const val DOLLAR_ZERO = "$0"

// engine.js:422 组引用扫描式（单遍、`\d+` 贪婪 = $10 整体解析）
private val GROUP_REF = Regex("""\$(\d+)|\$<([^>]+)>""")

// [...arguments] 末位 groups 对象哨兵（JS null 原型对象，字符串化即抛 TypeError）
private val GROUPS_OBJ = Any()

// TypeError 消息原文（对齐 JS 活体行为）
private const val ERR_TO_PRIMITIVE = "Cannot convert object to primitive value"
private const val ERR_NOT_A_FUNCTION = "finalString.replaceAll is not a function"

internal class RegexOutputLimitException : RuntimeException(WHY_BUDGET_OUTPUT)

// ST engine.js replace 等价：无 g 只换第一个匹配，有 g 顺序替换全部；手工拼接前后段（$ 字面插入）。
// 带 maxOutputChars 时在拼接每段前即时熔断，杜绝全局放大正则（如 /a/g -> 1000x）先撑爆堆内存再被事后拦截。
internal fun applyMatches(
    text: String,
    c: CompiledRegex,
    s: RegexScript,
    macroEval: ((String) -> String)?,
    maxOutputChars: Int? = null,
): String {
    if (!c.global) {
        val m = c.rx.find(text) ?: return text
        val rep = buildReplacement(s, m, text, c, macroEval)
        val totalLen = m.range.first.toLong() + rep.length + (text.length - (m.range.last + 1))
        if (maxOutputChars != null && totalLen > maxOutputChars) {
            throw RegexOutputLimitException()
        }
        return text.substring(0, m.range.first) + rep + text.substring(m.range.last + 1)
    }
    val sb = StringBuilder()
    var last = 0
    for (m in c.rx.findAll(text)) {
        val gap = m.range.first - last
        val rep = buildReplacement(s, m, text, c, macroEval)
        if (maxOutputChars != null && sb.length.toLong() + gap + rep.length > maxOutputChars) {
            throw RegexOutputLimitException()
        }
        sb.append(text, last, m.range.first)
        sb.append(rep)
        last = m.range.last + 1
    }
    val tail = text.length - last
    if (maxOutputChars != null && sb.length.toLong() + tail > maxOutputChars) {
        throw RegexOutputLimitException()
    }
    return sb.append(text, last, text.length).toString()
}

// 替换回调复刻：{{match}} → 字面 '$0'；GROUP_REF 单遍扫描（数字/命名组引用）；产物整体过 macroEval。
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
            // groups=args.last：模式无命名组或未声明名时均得 null → ''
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

// args 等价：[whole, g1..gn(未参与=null), offset, input]；含命名组时末位追加 groups 对象哨兵。
private fun buildArgs(m: MatchResult, input: String, hasNamed: Boolean): List<Any?> {
    val args = ArrayList<Any?>(m.groupValues.size + 3)
    args += m.value
    for (i in 1 until m.groupValues.size) args += m.groups[i]?.value
    args += m.range.first
    args += input
    if (hasNamed) args += GROUPS_OBJ
    return args
}

// JS falsy 判定 + filterString 分派：null/''/offset 0 → ''；String → filterString；Int>0/.groups 对象按 JS 弱类型抛 TypeError（由 RegexEngine.run 捕获）。
private fun jsTruthy(v: Any?, trims: List<String>, macroEval: ((String) -> String)?): String = when {
    v == null -> ""
    v is String -> if (v.isEmpty()) "" else filterString(v, trims, macroEval)
    v is Int -> if (v == 0) "" else {
        if (trims.isEmpty()) v.toString() else throw IllegalStateException(ERR_NOT_A_FUNCTION)
    }
    else -> throw IllegalStateException(if (trims.isEmpty()) ERR_TO_PRIMITIVE else ERR_NOT_A_FUNCTION)
}

// filterString 复刻：每条 trim 先过 macroEval 再字面删除。
private fun filterString(raw: String, trims: List<String>, macroEval: ((String) -> String)?): String {
    var out = raw
    for (t in trims) out = out.replace(macroEval?.invoke(t) ?: t, "")
    return out
}