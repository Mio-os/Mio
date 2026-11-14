package com.mine.minechat.core.editor.format

// 文件种类识别：纯函数，输入文件名，输出 FileKind。
// 判定三级，顺序不可换：
//   ① 完整文件名（Dockerfile / Makefile / .gitignore / LICENSE / gradlew 这类没有有意义的后缀）
//   ② 复合后缀（.d.ts 这种要看两段；.tar.gz 等二进制压缩包直接排除）
//   ③ 单后缀
// 任何一步认不出 → FileKind.Text（纯文本），永不抛异常、永不返回"不支持"。
object FileKindResolver {

    // 无后缀但语义明确的文件名（小写比较）
    private val byFileName: Map<String, FileKind> = mapOf(
        "dockerfile" to FileKind.Text,
        "makefile" to FileKind.Text,
        "cmakelists.txt" to FileKind.Text,
        "license" to FileKind.Text,
        "notice" to FileKind.Text,
        "readme" to FileKind.Markdown,
        "gradlew" to FileKind.Shell,
        "gradle.properties" to FileKind.Text,
        ".gitignore" to FileKind.Text,
        ".gitattributes" to FileKind.Text,
        ".editorconfig" to FileKind.Text,
        ".env" to FileKind.Text,
        ".bashrc" to FileKind.Shell,
        ".zshrc" to FileKind.Shell,
        ".profile" to FileKind.Shell,
        "cargo.toml" to FileKind.Toml,
        "cargo.lock" to FileKind.Toml,
        "go.mod" to FileKind.Text,
        "go.sum" to FileKind.Text,
    )

    // 复合后缀（小写、含点）
    private val byCompoundSuffix: Map<String, FileKind> = mapOf(
        ".d.ts" to FileKind.Typescript,
    )

    // 单后缀（小写、不含点）
    private val bySuffix: Map<String, FileKind> = buildMap {
        fun put(kind: FileKind, vararg exts: String) = exts.forEach { put(it, kind) }

        put(FileKind.Markdown, "md", "markdown", "mdx", "mdown", "mkd")
        put(FileKind.Json, "json", "jsonc", "json5", "ndjson", "jsonl", "geojson", "webmanifest")
        put(FileKind.Yaml, "yaml", "yml")
        put(FileKind.Toml, "toml")
        put(FileKind.Xml, "xml", "plist", "svg", "xsd", "xsl", "xslt", "pom")
        put(FileKind.Html, "html", "htm", "xhtml", "vue", "svelte")
        put(FileKind.Css, "css", "scss", "less", "sass", "styl")
        put(FileKind.Javascript, "js", "mjs", "cjs", "jsx")
        put(FileKind.Typescript, "ts", "tsx", "mts", "cts")
        put(FileKind.Kotlin, "kt", "kts")
        put(FileKind.Java, "java")
        put(FileKind.Python, "py", "pyw", "pyi")
        put(FileKind.C, "c", "h")
        put(FileKind.Cpp, "cpp", "cc", "cxx", "hpp", "hh", "hxx", "ino")
        put(FileKind.Shell, "sh", "bash", "zsh", "fish", "ksh", "command")
        put(FileKind.Sql, "sql", "ddl", "dml")
        // 显式纯文本：常见"一定没有语法"的格式
        put(
            FileKind.Text,
            "txt", "text", "log", "csv", "tsv", "ini", "conf", "cfg", "properties",
            "diff", "patch", "lrc", "srt", "vtt", "rst", "adoc", "asc",
        )
    }

    // 明确不属于文本编辑的（宁可判 Text 交给上游二进制嗅探，也不在这里假装能编辑）
    private val nonText: Set<String> = setOf(
        "gz", "zip", "7z", "rar", "tar", "bz2", "xz", "zst",
        "png", "jpg", "jpeg", "gif", "webp", "bmp", "ico", "pdf",
        "mp3", "mp4", "wav", "ogg", "webm", "mkv", "avi",
        "apk", "aar", "jar", "dex", "so", "dll", "exe", "bin", "ttf", "otf", "woff", "woff2",
    )

    // 识别入口：只依赖文件名，不读内容（内容嗅探由上游 readText 的 looksBinary 负责）
    fun resolve(fileName: String): FileKind {
        if (fileName.isBlank()) return FileKind.Text
        val name = fileName.trim()
        val lower = name.lowercase()

        // ① 完整文件名
        byFileName[lower]?.let { return it }

        // ② 复合后缀：从最后的点向左尝试两段
        val lastDot = lower.lastIndexOf('.')
        if (lastDot <= 0) return FileKind.Text
        val tail = lower.substring(lastDot + 1)
        // 二进制类直接按 Text 返回（上层 looksBinary 会拦；这里不谎称支持）
        if (tail in nonText) return FileKind.Text
        val beforeLast = lower.lastIndexOf('.', lastDot - 1)
        if (beforeLast > 0) {
            val compound = lower.substring(beforeLast)
            byCompoundSuffix[compound]?.let { return it }
        }

        // ③ 单后缀
        return bySuffix[tail] ?: FileKind.Text
    }
}
