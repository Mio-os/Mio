package com.mine.minechat.core.highlight.core

import java.util.regex.Pattern

/**
 * 一门语法的完整词法定义：名字、别名、**有序**规则表。
 *
 * 规则表顺序就是优先级：同一位置上先注册的规则先试、先命中者生效。语言文件里
 * 「注释在字符串前、关键字在函数名前」的排列本身就是语义的一部分，引擎不做任何额外仲裁。
 *
 * ⚠ 模式书写约定（违反由回归网的「拼回原文」不变式兜住，但别依赖兜底）：
 * 捕获组应平铺覆盖整段命中（不留缝）；不要在 lookaround 里留捕获组（用 `(?:…)`）。
 */
internal class Syntax internal constructor(
    internal val name: String,
    internal val aliases: Set<String>,
    internal val rules: List<SyntaxRule>,
)

/** 单条词法规则：一条在当前位置**锚定**尝试的正则 + 命中后的发射方式。 */
internal class SyntaxRule internal constructor(
    internal val pattern: Pattern,
    internal val emission: Emission,
)

/** 命中的文本怎么变成 token。 */
internal sealed interface Emission {

    /** 整段命中发成一个带 [scope] 的 token。 */
    class Single(val scope: String) : Emission

    /**
     * 按捕获组发射：[groupSpecs] 第 i 项作用于第 i+1 个捕获组（组 0 = 整段命中，恒不参与；
     * 超出清单长度的组按纯文本兜底）。典型用法：`(class\s+)(\w+)` 拆成关键字 + 类名两段。
     */
    class Groups(val groupSpecs: List<GroupSpec>) : Emission
}

/** 单个捕获组的发射规格。 */
internal sealed interface GroupSpec {

    /** 组文本发成一个带 [scope] 的 token。 */
    class Scoped(val scope: String) : GroupSpec

    /**
     * 组文本交给子语言递归分词（xml 的 `<script>` 内容、f-string / 模板串的内文）。
     * [fallbackScope] 是子语言未命中处的兜底 scope（null = 发回纯文本）——模板串内文
     * 传 `"string"`，让未插值部分保持串色。
     */
    class Sub(val language: String, val fallbackScope: String?) : GroupSpec
}

/** DSL：语言文件用它声明规则。 */
internal class SyntaxBuilder internal constructor(
    private val name: String,
    private val aliases: Set<String>,
) {
    private val rules = ArrayList<SyntaxRule>()

    /** 整段命中发成一个带 [scope] 的 token。 */
    internal fun rule(pattern: String, scope: String) {
        rules += SyntaxRule(Pattern.compile(pattern), Emission.Single(scope))
    }

    /** 按捕获组发射：[groupSpecs] 第 i 项作用于第 i+1 组（用 [scoped] / [sub] 构造）。 */
    internal fun rule(pattern: String, vararg groupSpecs: GroupSpec) {
        rules += SyntaxRule(Pattern.compile(pattern), Emission.Groups(groupSpecs.toList()))
    }

    internal fun build(): Syntax = Syntax(name, aliases, rules.toList())
}

/** 语言文件入口：声明名字、别名、规则。 */
internal fun syntax(name: String, aliases: Set<String> = emptySet(), build: SyntaxBuilder.() -> Unit): Syntax =
    SyntaxBuilder(name, aliases).apply(build).build()

/** 组文本带 [scope]（配合 [SyntaxBuilder.rule] 的捕获组重载）。 */
internal fun scoped(scope: String): GroupSpec = GroupSpec.Scoped(scope)

/** 组文本交给子语言 [language]（注册名或内部名）递归分词。 */
internal fun sub(language: String, fallbackScope: String? = null): GroupSpec = GroupSpec.Sub(language, fallbackScope)
