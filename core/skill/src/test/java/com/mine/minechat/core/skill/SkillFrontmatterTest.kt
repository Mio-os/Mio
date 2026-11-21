package com.mine.minechat.core.skill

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
}
