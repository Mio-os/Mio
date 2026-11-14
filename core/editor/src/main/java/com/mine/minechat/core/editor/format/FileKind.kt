package com.mine.minechat.core.editor.format

// 文件种类：编辑器只关心「用什么语法染色」，不知道任何业务含义。
// Text = 纯文本：不是"不支持"，而是"不着色"——这正是 highlight 引擎未收录语言的天然回落。
enum class FileKind(val syntax: String?) {
    // 无语法：纯文本（.txt/.log/无后缀未知文件/任何未收录格式）
    Text(null),

    Markdown("markdown"),
    Json("json"),
    Yaml("yaml"),
    Toml("toml"),
    Xml("xml"),
    Html("xml"),
    Css("css"),
    Javascript("javascript"),
    Typescript("javascript"),
    Kotlin("kotlin"),
    Java("java"),
    Python("python"),
    C("c"),
    Cpp("cpp"),
    Shell("bash"),
    Sql("sql"),
    ;

    // 交给 CodeHighlighter 的语言名（null = 不可着色）
    val language: String? get() = syntax

    // 是否等宽字体呈现（代码 / 结构化数据用等宽，散文用比例字体）
    val monospace: Boolean get() = this != Text && this != Markdown
}
