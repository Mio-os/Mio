package com.mine.minechat.core.domain.variable

/**
 * lodash 风格路径 → 段列表。
 *
 * 为什么需要它：MVU 的 `pathFix`（`update_variables.ts:687-763`）会把作者写的路径**规范化成 lodash 路径**
 * （`foo["a b"].c` / `a[0]` / `武器栏[0]`），随后整条路径交给 lodash 的 `_.set/_.get/_.has` 解释。
 * 本端没有 lodash ⇒ 这段「字符串 → 段」的活必须自己补上 —— 这是本功能文件数比方案 §3.4 列的
 * 「五件」多的唯一原因（JS 侧这段是免费的，不是设计变更）。
 *
 * 段语义 = lodash `stringToPath`：
 *  - `[...]` 内的内容去引号、去转义后作**字符串键**（纯数字也一样，落到数组上时再按数字解释）；
 *  - `[` 不成对时当普通字符（防御：畸形路径不抛异常、退化成字面键）；
 *  - `.` 分点；空段忽略。
 */
internal object LodashPath {

    fun segments(path: String): List<String> {
        val out = mutableListOf<String>()
        val plain = StringBuilder()

        fun flushPlain() {
            if (plain.isNotEmpty()) {
                out += plain.toString()
                plain.clear()
            }
        }

        var i = 0
        while (i < path.length) {
            val c = path[i]
            when {
                c == '.' -> {
                    flushPlain()
                    i++
                }

                c == '[' -> {
                    val close = path.indexOf(']', startIndex = i + 1)
                    if (close < 0) {
                        // 畸形：没有闭合方括号 ⇒ 退化成普通字符，绝不抛
                        plain.append(c)
                        i++
                    } else {
                        flushPlain()
                        val inner = unquote(path.substring(i + 1, close).trim())
                        if (inner.isNotEmpty()) out += inner
                        i = close + 1
                    }
                }

                else -> {
                    plain.append(c)
                    i++
                }
            }
        }
        flushPlain()
        return out
    }

    /** 去掉成对的首尾引号（`"` / `'`）并还原 `\"`、`\\` —— 与 `pathFix` 的转义写法对应。 */
    private fun unquote(raw: String): String {
        val stripped = if (
            raw.length >= 2 &&
            (raw.first() == '"' || raw.first() == '\'') &&
            raw.last() == raw.first()
        ) {
            raw.substring(1, raw.length - 1)
        } else {
            raw
        }
        return stripped.replace("\\\"", "\"").replace("\\\\", "\\")
    }
}