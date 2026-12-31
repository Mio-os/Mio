package com.mine.mio.core.highlight.languages

import com.mine.mio.core.highlight.core.Syntax

// 语言注册表：名字/别名 → 语法；另含仅供子语言引用的内部语法。
// 加语言 = 加一个 languages/XxxLanguage.kt 文件 + 在 byAlias 注册区加一行 register(XXX)。
internal object Languages {

    // 用户可请求的语法：名字 + 全部别名（解析前统一转小写）→ 定义。
    private val byAlias: Map<String, Syntax> = buildMap {
        fun register(syntax: Syntax) {
            (sequenceOf(syntax.name) + syntax.aliases).forEach { key ->
                require(!containsKey(key)) { "语法名/别名冲突：$key（${syntax.name}）" }
                put(key, syntax)
            }
        }
        register(BASH)
        register(CPP)
        register(CSS)
        register(GO)
        register(JAVA)
        register(JAVASCRIPT)
        register(JSON)
        register(KOTLIN)
        register(MARKDOWN)
        register(PYTHON)
        register(RUST)
        register(SQL)
        register(SSE)
        register(TYPESCRIPT)
        register(XML)
        register(YAML)
    }

    // 内部子语法（名字不出现在 byAlias，不对外部调用方可见）。
    private val internalSyntaxes: Map<String, Syntax> = mapOf(
        "bash-string" to BASH_STRING,
        "python-fstring" to PYTHON_FSTRING,
        "js-template" to JS_TEMPLATE,
        "kotlin-template" to KOTLIN_TEMPLATE,
        "sse-json" to SSE_JSON,
    )

    // 语言名或别名（容忍大小写 / 首尾空白）→ 语法；未收录返回 null。
    internal fun resolve(language: String): Syntax? = byAlias[language.trim().lowercase()]

    // 子语言名（内部名或注册名）→ 语法；查不到返回 null（引擎对该组退纯文本，不抛）。
    internal fun resolveForSub(name: String): Syntax? = internalSyntaxes[name] ?: byAlias[name]
}
