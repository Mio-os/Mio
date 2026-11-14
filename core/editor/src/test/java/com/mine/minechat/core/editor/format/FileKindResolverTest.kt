package com.mine.minechat.core.editor.format

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// 格式识别：三级判定顺序 + 未知回落纯文本（绝不"不支持"）
class FileKindResolverTest {

    private fun kind(name: String) = FileKindResolver.resolve(name)

    @Test
    fun `常见文本格式全部识别`() {
        assertEquals(FileKind.Markdown, kind("README.md"))
        assertEquals(FileKind.Markdown, kind("方案.markdown"))
        assertEquals(FileKind.Json, kind("config.json"))
        assertEquals(FileKind.Yaml, kind("app.yaml"))
        assertEquals(FileKind.Yaml, kind("ci.yml"))
        assertEquals(FileKind.Toml, kind("Cargo.toml"))
        assertEquals(FileKind.Xml, kind("pom.xml"))
        assertEquals(FileKind.Html, kind("index.html"))
        assertEquals(FileKind.Css, kind("main.scss"))
        assertEquals(FileKind.Javascript, kind("app.js"))
        assertEquals(FileKind.Typescript, kind("app.ts"))
        assertEquals(FileKind.Kotlin, kind("Main.kt"))
        assertEquals(FileKind.Java, kind("Main.java"))
        assertEquals(FileKind.Python, kind("run.py"))
        assertEquals(FileKind.C, kind("a.c"))
        assertEquals(FileKind.Cpp, kind("a.cpp"))
        assertEquals(FileKind.Shell, kind("deploy.sh"))
        assertEquals(FileKind.Sql, kind("init.sql"))
    }

    // 纯文本不是"不支持"：它是有意义的种类（不着色，但全功能编辑）
    @Test
    fun `纯文本与无后缀回落 Text`() {
        assertEquals(FileKind.Text, kind("notes.txt"))
        assertEquals(FileKind.Text, kind("server.log"))
        assertEquals(FileKind.Text, kind("data.csv"))
        assertEquals(FileKind.Text, kind("unknown.zzz"))
        assertEquals(FileKind.Text, kind("noextension"))
        assertEquals(FileKind.Text, kind(""))
    }

    @Test
    fun `按完整文件名识别`() {
        assertEquals(FileKind.Shell, kind("gradlew"))
        assertEquals(FileKind.Text, kind("Dockerfile"))
        assertEquals(FileKind.Text, kind("Makefile"))
        assertEquals(FileKind.Text, kind(".gitignore"))
        assertEquals(FileKind.Text, kind(".env"))
        assertEquals(FileKind.Shell, kind(".bashrc"))
        assertEquals(FileKind.Markdown, kind("README"))
    }

    @Test
    fun `复合后缀优先于单后缀`() {
        // .d.ts 必须判 Typescript，不能落到 "ts" 之外的意外分支
        assertEquals(FileKind.Typescript, kind("types.d.ts"))
    }

    @Test
    fun `大小写不敏感`() {
        assertEquals(FileKind.Markdown, kind("README.MD"))
        assertEquals(FileKind.Json, kind("CONFIG.JSON"))
    }

    @Test
    fun `二进制后缀不谎称可编辑`() {
        assertEquals(FileKind.Text, kind("photo.png"))
        assertEquals(FileKind.Text, kind("lib.so"))
        assertEquals(FileKind.Text, kind("archive.zip"))
        // 且它们都不带语法
        assertEquals(null, kind("photo.png").syntax)
    }

    @Test
    fun `纯文本与 markdown 不是等宽`() {
        // 散文用比例字体更好读，代码类才等宽
        assertEquals(false, FileKind.Text.monospace)
        assertEquals(false, FileKind.Markdown.monospace)
        assertEquals(true, FileKind.Json.monospace)
        assertEquals(true, FileKind.Kotlin.monospace)
    }
}
