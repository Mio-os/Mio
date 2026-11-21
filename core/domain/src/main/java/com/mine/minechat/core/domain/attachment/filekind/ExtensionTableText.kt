package com.mine.minechat.core.domain.attachment.filekind

// 文本/代码族扩展名（判定层第 2 层 · 文本半表，自 ExtensionTable.kt 拆出守 300 行硬门）：
// 全部归 FileKind.Text——可进文本通道（workenv 读取 / prompt 内联）。
// 表覆盖常见后缀；未知后缀回落内容扫描（无 NUL + 控制字符率低即文本），不瞎猜。
internal val TEXT_ENTRY: Map<String, FileKind> = mapOf(
    // 文档 / 数据
    "txt" to FileKind.Text, "text" to FileKind.Text, "log" to FileKind.Text,
    "md" to FileKind.Text, "markdown" to FileKind.Text, "mdx" to FileKind.Text,
    "rst" to FileKind.Text, "org" to FileKind.Text, "adoc" to FileKind.Text,
    "csv" to FileKind.Text, "tsv" to FileKind.Text, "json" to FileKind.Text,
    "jsonl" to FileKind.Text, "xml" to FileKind.Text, "yaml" to FileKind.Text,
    "yml" to FileKind.Text, "toml" to FileKind.Text, "ini" to FileKind.Text,
    "cfg" to FileKind.Text, "conf" to FileKind.Text, "properties" to FileKind.Text,
    "env" to FileKind.Text,
    // 标记 / 样式 / 前端组件
    "html" to FileKind.Text, "htm" to FileKind.Text, "xhtml" to FileKind.Text,
    "css" to FileKind.Text, "scss" to FileKind.Text, "sass" to FileKind.Text,
    "less" to FileKind.Text, "styl" to FileKind.Text, "vue" to FileKind.Text,
    "svelte" to FileKind.Text, "astro" to FileKind.Text,
    // 代码
    "kt" to FileKind.Text, "kts" to FileKind.Text, "java" to FileKind.Text,
    "py" to FileKind.Text, "pyw" to FileKind.Text, "rb" to FileKind.Text,
    "rs" to FileKind.Text, "go" to FileKind.Text, "c" to FileKind.Text,
    "h" to FileKind.Text, "cpp" to FileKind.Text, "hpp" to FileKind.Text,
    "cc" to FileKind.Text, "hh" to FileKind.Text, "cxx" to FileKind.Text,
    "hxx" to FileKind.Text, "cs" to FileKind.Text, "js" to FileKind.Text,
    "mjs" to FileKind.Text, "cjs" to FileKind.Text, "jsx" to FileKind.Text,
    "ts" to FileKind.Text, "tsx" to FileKind.Text, "m" to FileKind.Text,
    "swift" to FileKind.Text, "php" to FileKind.Text, "pl" to FileKind.Text,
    "pm" to FileKind.Text, "lua" to FileKind.Text, "scala" to FileKind.Text,
    "groovy" to FileKind.Text, "gradle" to FileKind.Text, "sbt" to FileKind.Text,
    "sql" to FileKind.Text, "r" to FileKind.Text, "jl" to FileKind.Text,
    "dart" to FileKind.Text, "nim" to FileKind.Text, "zig" to FileKind.Text,
    "ex" to FileKind.Text, "exs" to FileKind.Text, "erl" to FileKind.Text,
    "hrl" to FileKind.Text, "hs" to FileKind.Text, "ml" to FileKind.Text,
    "mli" to FileKind.Text, "fs" to FileKind.Text, "fsx" to FileKind.Text,
    "fsi" to FileKind.Text, "clj" to FileKind.Text, "cljs" to FileKind.Text,
    "cljc" to FileKind.Text, "edn" to FileKind.Text, "proto" to FileKind.Text,
    "graphql" to FileKind.Text, "tf" to FileKind.Text, "hcl" to FileKind.Text,
    "nix" to FileKind.Text,
    // 脚本 / shell
    "sh" to FileKind.Text, "bash" to FileKind.Text, "zsh" to FileKind.Text,
    "ksh" to FileKind.Text, "fish" to FileKind.Text, "ps1" to FileKind.Text,
    "bat" to FileKind.Text, "cmd" to FileKind.Text,
    // 其他文本：diff / 字幕 / 排版 / 构建脚本
    "diff" to FileKind.Text, "patch" to FileKind.Text, "srt" to FileKind.Text,
    "vtt" to FileKind.Text, "ass" to FileKind.Text, "ssa" to FileKind.Text,
    "sub" to FileKind.Text, "tex" to FileKind.Text, "bib" to FileKind.Text,
    "makefile" to FileKind.Text, "cmake" to FileKind.Text, "mk" to FileKind.Text,
    "dockerfile" to FileKind.Text,
    // svg 刻意归 Text：它是 XML 源码——vision 通道解码不了 SVG（会被静默丢弃），
    // 模型读源码反而可用；svgz 是 gzip 容器，归 Archive（见 ExtensionTable.kt）
    "svg" to FileKind.Text,
)
