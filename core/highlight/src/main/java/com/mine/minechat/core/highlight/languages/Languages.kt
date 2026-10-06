package com.mine.minechat.core.highlight.languages

import com.mine.minechat.core.highlight.core.Syntax

/**
 * 语言注册表：用户可请求的语法（按名字/别名解析）+ 仅供
 * [com.mine.minechat.core.highlight.core.GroupSpec.Sub] 引用的内部语法
 * （模板串内文 / f-string 内文，按内部名解析）。
 *
 * **加一门语言 = 两步**（这正是本模块的扩展形态）：
 * 1. 新建 `languages/XxxLanguage.kt`——一个文件一个语言，照 [PYTHON] 的写法用
 *    `syntax("xxx", 别名…) { rule(…) … }` 返回一个 [Syntax]；
 * 2. 在下面的 [byAlias] 注册区加一行 `register(XXX)`。
 * 引擎与规则模型对语言一无所知，其余什么都不用动。注册顺序**无关紧要**
 * （没有自动检测，不做 relevance 竞争），按字母序登记即可读性最好。
 */
internal object Languages {

    /** 用户可请求的语法：名字 + 全部别名（解析前统一转小写）→ 定义。 */
    private val byAlias: Map<String, Syntax> = buildMap {
        fun register(syntax: Syntax) {
            (sequenceOf(syntax.name) + syntax.aliases).forEach { key ->
                require(!containsKey(key)) { "语法名/别名冲突：$key（${syntax.name}）" }
                put(key, syntax)
            }
        }
        register(JAVASCRIPT)
        register(JSON)
        register(KOTLIN)
        register(PYTHON)
        register(XML)
    }

    /** 内部子语法（名字不出现在 [byAlias]，不对外部调用方可见）。 */
    private val internalSyntaxes: Map<String, Syntax> = mapOf(
        "python-fstring" to PYTHON_FSTRING,
        "js-template" to JS_TEMPLATE,
        "kotlin-template" to KOTLIN_TEMPLATE,
    )

    /** 语言名或别名（容忍大小写 / 首尾空白）→ 语法；未收录返回 null。 */
    internal fun resolve(language: String): Syntax? = byAlias[language.trim().lowercase()]

    /** 子语言名（内部名或注册名）→ 语法；查不到返回 null（引擎对该组退纯文本，不抛）。 */
    internal fun resolveForSub(name: String): Syntax? = internalSyntaxes[name] ?: byAlias[name]
}
