package com.mine.mio.feature.tools

import com.mine.mio.core.domain.tool.ALL_BUILTIN_TOOL_GROUP_IDS
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LocalToolSectionTest {

    @Test
    fun `本地工具分区精确覆盖全部 20 个标准工具组且无重复无遗漏`() {
        val sectionGroupIds = LocalToolSection.entries.flatMap { it.groupIds.toList() }
        assertEquals(20, sectionGroupIds.size)
        assertEquals(sectionGroupIds.size, sectionGroupIds.toSet().size)
        assertEquals(ALL_BUILTIN_TOOL_GROUP_IDS.toSet(), sectionGroupIds.toSet())
    }
}
