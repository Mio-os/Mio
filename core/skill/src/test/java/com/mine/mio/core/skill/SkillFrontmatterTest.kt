package com.mine.mio.core.skill

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// frontmatter 解析契约：标准必填/宽容忽略/半残丢弃/模板可回环
class SkillFrontmatterTest {

    @Test
    fun parseStandardFrontmatter() {
        val text = """
            ---
            name: excel-formulas
            description: Excel 公式编写与排错指南
            license: MIT
            when_to_use: 任何涉及公式的时候
            ---
            # 正文
            指令内容
        """.trimIndent()
        val parsed = SkillFrontmatter.parse(text)
        assertEquals("excel-formulas", parsed?.name)
        assertEquals("Excel 公式编写与排错指南", parsed?.description)
        // 未知字段（license/when_to_use）宽容忽略；正文 trim 后回传
        assertTrue(parsed?.body?.startsWith("# 正文") == true)
    }

    @Test
    fun parseMissingDescriptionDropsWholeSkill() {
        val text = "---\nname: a\n---\n正文"
        assertNull(SkillFrontmatter.parse(text))
    }

    @Test
    fun parseMissingNameDropsWholeSkill() {
        val text = "---\ndescription: 只有描述\n---\n正文"
        assertNull(SkillFrontmatter.parse(text))
    }

    @Test
    fun parseNoFrontmatterIsNull() {
        assertNull(SkillFrontmatter.parse("就是一段普通文本，没有 frontmatter。"))
    }

    @Test
    fun parseUnclosedFrontmatterIsNull() {
        assertNull(SkillFrontmatter.parse("---\nname: a\ndescription: b\n正文没闭合"))
    }

    @Test
    fun templateRoundTrip() {
        val template = SkillFrontmatter.template("写作风格", "统一中文技术文档的行文风格")
        val parsed = SkillFrontmatter.parse(template)
        assertEquals("写作风格", parsed?.name)
        assertEquals("统一中文技术文档的行文风格", parsed?.description)
    }

    @Test
    fun descriptionOverlongTruncated() {
        val long = "x".repeat(2000)
        val text = "---\nname: a\ndescription: $long\n---\nbody"
        assertEquals(SkillFrontmatter.DESCRIPTION_MAX_CHARS, SkillFrontmatter.parse(text)?.description?.length)
    }

    @Test
    fun catalogLineFormat() {
        assertEquals("a：描述", SkillFrontmatter.catalogLine("a", "描述"))
    }

    @Test
    fun parseYamlMultilineLiteralAndFoldedDescriptions() {
        val literal = """
            ---
            name: release-check
            description: |
              第一行说明
              第二行说明
            ---
            正文
        """.trimIndent()
        val parsedLiteral = SkillFrontmatter.parse(literal)
        assertEquals("release-check", parsedLiteral?.name)
        assertEquals("第一行说明\n第二行说明", parsedLiteral?.description)

        val folded = """
            ---
            name: folded-skill
            description: >-
              用于审查代码
              并输出精简报告
            ---
            正文
        """.trimIndent()
        val parsedFolded = SkillFrontmatter.parse(folded)
        assertEquals("folded-skill", parsedFolded?.name)
        assertEquals("用于审查代码 并输出精简报告", parsedFolded?.description)
    }

    @Test
    fun parseAllowedToolsAllFormatsAndBaseNameExtraction() {
        val spaceSeparated = """
            ---
            name: git-flow
            description: Git 提交流程
            allowed-tools: workenv_read workenv_shell(git diff:*) workenv_glob
            ---
            正文
        """.trimIndent()
        assertEquals(
            listOf("workenv_read", "workenv_shell(git diff:*)", "workenv_glob"),
            SkillFrontmatter.parse(spaceSeparated)?.allowedTools,
        )
        assertEquals("workenv_shell", SkillFrontmatter.toolNameOf("workenv_shell(git diff:*)"))

        val blockList = """
            ---
            name: list-skill
            description: 列表格式
            allowed-tools:
              - workenv_read
              - workenv_grep
            ---
            正文
        """.trimIndent()
        assertEquals(listOf("workenv_read", "workenv_grep"), SkillFrontmatter.parse(blockList)?.allowedTools)

        val flowList = """
            ---
            name: flow-skill
            description: 行内数组
            allowed_tools: [workenv_read, workenv_write]
            ---
            正文
        """.trimIndent()
        assertEquals(listOf("workenv_read", "workenv_write"), SkillFrontmatter.parse(flowList)?.allowedTools)
    }

    @Test
    fun parseTolerantFallbackWhenDescriptionContainsUnquotedColon() {
        val text = """
            ---
            name: cn-skill
            description: 场景: 遇到构建失败时按步骤排查
            allowed-tools:
              - workenv_read
            ---
            正文内容
        """.trimIndent()
        val parsed = SkillFrontmatter.parse(text)
        assertEquals("cn-skill", parsed?.name)
        assertEquals("场景: 遇到构建失败时按步骤排查", parsed?.description)
        assertEquals(listOf("workenv_read"), parsed?.allowedTools)
        assertEquals("正文内容", parsed?.body)
    }
}
