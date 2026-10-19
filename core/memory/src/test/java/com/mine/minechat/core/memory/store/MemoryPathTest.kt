package com.mine.minechat.core.memory.store

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** 路径规范化契约（方案 §4.1）：虚拟路径是标识符，非法一律 null。 */
class MemoryPathTest {

    @Test
    fun `合法路径原样通过`() {
        assertEquals("/topics/food.md", normalizeMemoryPath("/topics/food.md"))
    }

    @Test
    fun `缺斜杠补前导`() {
        assertEquals("/profile.md", normalizeMemoryPath("profile.md"))
    }

    @Test
    fun `首尾空白容忍`() {
        assertEquals("/areas/taxes.md", normalizeMemoryPath("  /areas/taxes.md  "))
    }

    @Test
    fun `非 md 后缀拒`() {
        assertNull(normalizeMemoryPath("/topics/food.txt"))
        assertNull(normalizeMemoryPath("/topics/food"))
    }

    @Test
    fun `点号逃逸与隐藏段拒`() {
        assertNull(normalizeMemoryPath("/../etc/passwd.md"))
        assertNull(normalizeMemoryPath("/topics/.hidden.md"))
        assertNull(normalizeMemoryPath("/topics//food.md"))
    }

    @Test
    fun `反斜杠与控制字符拒`() {
        assertNull(normalizeMemoryPath("/topics\\food.md"))
        assertNull(normalizeMemoryPath("/topics/fo\u0000od.md"))
    }

    @Test
    fun `超长路径拒`() {
        assertNull(normalizeMemoryPath("/${"a".repeat(130)}.md"))
    }

    @Test
    fun `文件名推标题`() {
        assertEquals("Frontend Tooling", memoryTitleOfName("frontend-tooling"))
        assertEquals("饮食", memoryTitleOfName("饮食"))
    }
}
