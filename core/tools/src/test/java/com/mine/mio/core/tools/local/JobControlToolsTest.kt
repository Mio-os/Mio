package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.tool.BackgroundJobCenter
import com.mine.mio.core.domain.tool.BackgroundJobSnapshot
import com.mine.mio.core.domain.tool.JobArtifact
import com.mine.mio.core.domain.tool.JobKind
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class JobControlToolsTest {

    private class FakeCenter(
        items: List<BackgroundJobSnapshot>,
        private val outputs: Map<String, String> = emptyMap(),
    ) : BackgroundJobCenter {
        override val jobs: StateFlow<List<BackgroundJobSnapshot>> = MutableStateFlow(items)
        val cancelled = mutableListOf<String>()
        override suspend fun readOutput(id: String): String = outputs[id].orEmpty()
        override fun cancel(id: String) { cancelled += id }
    }

    private fun ctx(tool: Tool) = ToolCallContext(tool, tool.definition.name, JsonObject(emptyMap()), "s1")

    @Test
    fun `job_output 分片读取并提示续读偏移`() = runBlocking {
        val center = FakeCenter(
            items = listOf(BackgroundJobSnapshot(id = "mcp-1", state = "finished", startedAt = 1L, kind = JobKind.MCP, title = "crawl")),
            outputs = mapOf("mcp-1" to "0123456789ABCDEF"),
        )
        val tool = JobOutputTool(center)
        val page1 = tool.invoke(buildJsonObject { put("job_id", "mcp-1"); put("offset", 0); put("limit", 10) }, ctx(tool))
        assertFalse(page1.isError)
        assertTrue(page1.text.startsWith("0123456789"))
        assertTrue("offset=10" in page1.text)

        val page2 = tool.invoke(buildJsonObject { put("job_id", "mcp-1"); put("offset", 10); put("limit", 10) }, ctx(tool))
        assertEquals("ABCDEF", page2.text)
    }

    @Test
    fun `job_cancel 运行中取消且已结束幂等`() = runBlocking {
        val center = FakeCenter(
            items = listOf(
                BackgroundJobSnapshot(id = "media-1", state = "running", startedAt = 2L, kind = JobKind.MEDIA, title = "视频"),
                BackgroundJobSnapshot(
                    id = "media-2",
                    state = "finished",
                    startedAt = 1L,
                    kind = JobKind.MEDIA,
                    title = "图片",
                    artifacts = listOf(JobArtifact("image", "mio-image://v1/abc")),
                ),
            ),
        )
        val cancelTool = JobCancelTool(center)
        val r1 = cancelTool.invoke(buildJsonObject { put("job_id", "media-1") }, ctx(cancelTool))
        assertFalse(r1.isError)
        assertEquals(listOf("media-1"), center.cancelled)

        val r2 = cancelTool.invoke(buildJsonObject { put("job_id", "media-2") }, ctx(cancelTool))
        assertTrue("无需取消" in r2.text)
        assertEquals(listOf("media-1"), center.cancelled)

        val listTool = JobListTool(center)
        val listed = listTool.invoke(JsonObject(emptyMap()), ctx(listTool)).text
        assertTrue("(媒体)" in listed)
        assertTrue("mio-image://v1/abc" in listed)
    }
}
