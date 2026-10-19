package com.mine.minechat.core.memory.store

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** frontmatter 纯函数契约：宽容解析（围栏残缺不丢正文）+ 字段往返。 */
class MemoryFrontmatterTest {

    @Test
    fun `解析基础字段与正文`() {
        val parsed = MemoryFrontmatter.parse(
            "---\nname: food\ntitle: 饮食\ndescription: 用户忌口与偏好\naliases: [吃, 饮食习惯]\n---\n\n- [stated] 不吃香菜\n",
        )
        assertEquals("饮食", parsed.values["title"])
        assertEquals("用户忌口与偏好", parsed.values["description"])
        assertEquals(listOf("吃", "饮食习惯"), MemoryFrontmatter.parseAliases(parsed.values["aliases"].orEmpty()))
        assertEquals("- [stated] 不吃香菜", parsed.body)
    }

    @Test
    fun `值含冒号不炸（首个冒号切分）`() {
        val parsed = MemoryFrontmatter.parse("---\ndescription: 深圳市南山区：科技公司\n---\n正文")
        assertEquals("深圳市南山区：科技公司", parsed.values["description"])
    }

    @Test
    fun `无围栏时整段是正文`() {
        val parsed = MemoryFrontmatter.parse("只有正文没有 frontmatter")
        assertTrue(parsed.values.isEmpty())
        assertEquals("只有正文没有 frontmatter", parsed.body)
    }

    @Test
    fun `无闭合围栏整段是正文（不丢数据）`() {
        val content = "---\ntitle: 半截\n没有闭合"
        val parsed = MemoryFrontmatter.parse(content)
        assertTrue(parsed.values.isEmpty())
        assertEquals(content, parsed.body)
    }

    @Test
    fun `字段拼装往返且未知键保真`() {
        val composed = MemoryFrontmatter.compose(
            name = "food",
            title = "饮食",
            description = "忌口",
            aliases = listOf("吃"),
            body = "正文行",
            extra = mapOf("custom" to "value"),
        )
        val parsed = MemoryFrontmatter.parse(composed)
        assertEquals("饮食", parsed.values["title"])
        assertEquals("忌口", parsed.values["description"])
        assertEquals(listOf("吃"), MemoryFrontmatter.parseAliases(parsed.values["aliases"].orEmpty()))
        assertEquals("value", parsed.values["custom"])
        assertEquals("正文行", parsed.body)
    }
}
