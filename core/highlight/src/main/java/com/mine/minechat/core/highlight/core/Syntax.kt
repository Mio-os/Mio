package com.mine.minechat.core.highlight.core

import java.util.regex.Pattern

// 一门语法的词法定义：名字、别名、有序规则表（顺序即优先级，先注册先命中）。
internal class Syntax internal constructor(
    internal val name: String,
    internal val aliases: Set<String>,
    internal val rules: List<SyntaxRule>,
)

// 单条词法规则：当前位置锚定尝试的正则 + 命中后的发射方式。
internal class SyntaxRule internal constructor(
    internal val pattern: Pattern,
    internal val emission: Emission,
)

// 命中的文本怎么变成 token。
internal sealed interface Emission {

    // 整段命中发成一个带 scope 的 token。
    class Single(val scope: String) : Emission

    // 按捕获组发射：groupSpecs 第 i 项作用于第 i+1 个捕获组，超出清单长度的组按纯文本兜底。
    class Groups(val groupSpecs: List<GroupSpec>) : Emission
}

// 单个捕获组的发射规格。
internal sealed interface GroupSpec {

    // 组文本发成一个带 scope 的 token。
    class Scoped(val scope: String) : GroupSpec

    // 组文本交给子语言递归分词；fallbackScope 是子语言未命中处的兜底 scope（null = 纯文本）。
    class Sub(val language: String, val fallbackScope: String?) : GroupSpec
}

// DSL：语言文件用它声明规则。
internal class SyntaxBuilder internal constructor(
    private val name: String,
    private val aliases: Set<String>,
) {
    private val rules = ArrayList<SyntaxRule>()

    // 整段命中发成一个带 scope 的 token。
    internal fun rule(pattern: String, scope: String) {
        rules += SyntaxRule(Pattern.compile(pattern), Emission.Single(scope))
    }

    // 按捕获组发射：groupSpecs 第 i 项作用于第 i+1 组（用 scoped / sub 构造）。
    internal fun rule(pattern: String, vararg groupSpecs: GroupSpec) {
        rules += SyntaxRule(Pattern.compile(pattern), Emission.Groups(groupSpecs.toList()))
    }

    internal fun build(): Syntax = Syntax(name, aliases, rules.toList())
}

// 语言文件入口：声明名字、别名、规则。
internal fun syntax(name: String, aliases: Set<String> = emptySet(), build: SyntaxBuilder.() -> Unit): Syntax =
    SyntaxBuilder(name, aliases).apply(build).build()

// 组文本带 scope（配合捕获组重载）。
internal fun scoped(scope: String): GroupSpec = GroupSpec.Scoped(scope)

// 组文本交给子语言递归分词。
internal fun sub(language: String, fallbackScope: String? = null): GroupSpec = GroupSpec.Sub(language, fallbackScope)
