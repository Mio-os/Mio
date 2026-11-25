package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.generation.VideoGenerationService
import com.mine.mio.core.domain.generation.VideoPhase
import com.mine.mio.core.domain.generation.VideoTask
import com.mine.mio.core.domain.tool.AgentEvent
import com.mine.mio.core.domain.tool.BackgroundResultSink
import com.mine.mio.core.domain.tool.JobKind
import com.mine.mio.core.domain.tool.JobCancelAction
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.ToolResultContent
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MediaJobProviderTest {

    @Test
    fun `会话视频进后台中心且终态带产物回流，创作库视频严格隔离`() = runBlocking {
        val tasks = MutableStateFlow<List<VideoTask>>(emptyList())
        val stopped = CopyOnWriteArrayList<String>()
        val events = CopyOnWriteArrayList<AgentEvent>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val fakeVideo = object : VideoGenerationService {
            override val tasks = tasks
            override fun observe(id: String) = flowOf(null)
            override suspend fun submit(profileId: String, prompt: String, owner: String, operation: String) = error("unused")
            override suspend fun find(id: String, owner: String) = null
            override suspend fun stopTracking(id: String) { stopped += id }
            override suspend fun resume(id: String) = Unit
            override suspend fun removeWork(id: String) = Unit
            override fun file(task: VideoTask) = null
        }
        try {
            val provider = MediaJobProvider(videos = fakeVideo, sink = BackgroundResultSink { events += it }, scope = scope)
            delay(50)

            // 创作库任务绝不进后台中心也不发 AgentEvent
            tasks.value = listOf(VideoTask("lib-1", "library", "海浪", "阿里云", VideoPhase.DONE, "", 10L, 5000))
            delay(100)
            assertTrue(provider.jobs.value.isEmpty())
            assertTrue(events.isEmpty())

            // 会话视频任务进入后台中心，终态自动回流产物引用
            provider.trackSessionTask("vid-1", RunContext(), notify = true)
            tasks.value = listOf(VideoTask("vid-1", "session:s1", "落日", "阿里云", VideoPhase.SUBMITTING, "", 19L, 0))
            delay(100)
            assertEquals(JobCancelAction.UNSUPPORTED, provider.jobs.value.single().cancelAction)
            tasks.value = listOf(VideoTask("vid-1", "session:s1", "落日", "阿里云", VideoPhase.RUNNING, "", 20L, 0))
            delay(100)
            assertEquals(1, provider.jobs.value.size)
            assertEquals(JobKind.MEDIA, provider.jobs.value.single().kind)
            assertEquals("running", provider.jobs.value.single().state)
            assertEquals(JobCancelAction.STOP_TRACKING, provider.jobs.value.single().cancelAction)

            tasks.value = listOf(VideoTask("vid-1", "session:s1", "落日", "阿里云", VideoPhase.DONE, "", 30L, 5000))
            repeat(20) {
                if (events.isNotEmpty()) return@repeat
                delay(50)
            }
            assertEquals(1, events.size)
            val ev = events.single()
            assertEquals("s1", ev.sessionId)
            assertTrue(ev.notify)
            assertEquals("mio-video://v1/vid-1", ev.artifacts.single().uri)
            assertEquals("generate_video", ev.sourceTool)
            assertTrue("mio-video://v1/vid-1" in ev.text)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `后台生图支持静默 notify=false 与运行中取消`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val events = CopyOnWriteArrayList<AgentEvent>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val provider = MediaJobProvider(sink = BackgroundResultSink { events += it }, scope = scope)
            val jobId = provider.startImageJob("插画", "s1", RunContext(silentBackgroundJobs = true), notify = false) {
                gate.await()
                ToolResultContent("完成", images = listOf("mio-image://v1/img-1"))
            }
            assertEquals("running", provider.jobs.value.single { it.id == jobId }.state)
            assertEquals(JobCancelAction.CANCEL, provider.jobs.value.single { it.id == jobId }.cancelAction)

            gate.complete(Unit)
            repeat(20) {
                if (events.isNotEmpty()) return@repeat
                delay(50)
            }
            assertEquals(1, events.size)
            assertFalse(events.single().notify)
            assertEquals("generate_image", events.single().sourceTool)
            assertEquals("mio-image://v1/img-1", events.single().artifacts.single().uri)
            assertEquals("finished", provider.jobs.value.single { it.id == jobId }.state)
        } finally {
            scope.cancel()
        }
    }
}
