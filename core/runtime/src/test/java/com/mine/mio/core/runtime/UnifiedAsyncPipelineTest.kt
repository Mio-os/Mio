package com.mine.mio.core.runtime

import com.mine.mio.core.domain.tool.BackgroundJobSnapshot
import com.mine.mio.core.domain.tool.JobArtifact
import com.mine.mio.core.domain.tool.JobKind
import com.mine.mio.core.domain.tool.JobProvider
import com.mine.mio.core.domain.tool.formatJobSettlementText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class UnifiedAsyncPipelineTest {

    private class FakeProvider(
        override val kind: JobKind,
        initial: List<BackgroundJobSnapshot>,
        private val outputs: Map<String, String> = emptyMap(),
    ) : JobProvider {
        val state = MutableStateFlow(initial)
        override val jobs: StateFlow<List<BackgroundJobSnapshot>> = state
        val cancelled = mutableListOf<String>()
        override suspend fun readOutput(id: String): String = outputs[id].orEmpty()
        override fun cancel(id: String) { cancelled += id }
    }

    @Test
    fun `聚合中心按时间倒序合并多家族并精准路由读写与取消`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val shell = FakeProvider(
                JobKind.SHELL,
                listOf(BackgroundJobSnapshot(id = "bg-1", state = "finished", startedAt = 100L, kind = JobKind.SHELL, title = "ls")),
                mapOf("bg-1" to "shell-log"),
            )
            val mcp = FakeProvider(
                JobKind.MCP,
                listOf(BackgroundJobSnapshot(id = "mcp-1", state = "running", startedAt = 300L, kind = JobKind.MCP, title = "fetch")),
                mapOf("mcp-1" to "mcp-body"),
            )
            val media = FakeProvider(
                JobKind.MEDIA,
                listOf(BackgroundJobSnapshot(id = "med-1", state = "running", startedAt = 200L, kind = JobKind.MEDIA, title = "video")),
            )
            val center = CompositeBackgroundJobCenter(listOf(shell, mcp, media), scope)
            delay(50)

            assertEquals(listOf("mcp-1", "med-1", "bg-1"), center.jobs.value.map { it.id })
            assertEquals("shell-log", center.readOutput("bg-1"))
            assertEquals("mcp-body", center.readOutput("mcp-1"))

            center.cancel("mcp-1")
            assertEquals(listOf("mcp-1"), mcp.cancelled)
            assertTrue(shell.cancelled.isEmpty())
            assertTrue(media.cancelled.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `统一回执正文短文内联且超长截断并附产物与分页指引`() {
        val shortText = formatJobSettlementText(
            jobId = "media-1",
            kindLabel = "视频作业",
            title = "海浪",
            succeeded = true,
            body = "已完成",
            artifacts = listOf(JobArtifact("video", "mio-video://v1/media-1", "视频作品")),
        )
        assertTrue("mio-video://v1/media-1" in shortText)
        assertTrue("已完成" in shortText)

        val hugeBody = "A".repeat(3_000)
        val truncated = formatJobSettlementText(
            jobId = "mcp-9",
            kindLabel = "MCP 作业",
            title = "search",
            succeeded = true,
            body = hugeBody,
        )
        assertTrue(truncated.length < 2_400)
        assertTrue("""job_output(job_id="mcp-9", offset=2048)""" in truncated)
    }
}
