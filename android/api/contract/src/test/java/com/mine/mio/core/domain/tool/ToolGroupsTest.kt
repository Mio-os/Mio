package com.mine.mio.core.domain.tool

import kotlin.test.Test
import kotlin.test.assertEquals

class ToolGroupsTest {

    @Test
    fun canonicalBuiltinToolGroupsMatchExact20Ids() {
        val expected = listOf(
            "web_search",
            "google",
            "web_fetch",
            "knowledge",
            "workspace",
            "media",
            "memory",
            "skill",
            "agent",
            "session",
            "context",
            "job",
            "interaction",
            "goal",
            "todo",
            "schedule",
            "tool_search",
            "browser",
            "device",
            "config",
        )
        assertEquals(20, ALL_BUILTIN_TOOL_GROUP_IDS.size)
        assertEquals(expected, ALL_BUILTIN_TOOL_GROUP_IDS)
        assertEquals(20, ALL_BUILTIN_TOOL_GROUP_IDS.toSet().size)
    }
}
