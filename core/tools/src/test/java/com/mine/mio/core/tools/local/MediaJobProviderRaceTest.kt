package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.generation.ComfyImageJobs
import com.mine.mio.core.domain.generation.ImageJob
import com.mine.mio.core.domain.tool.AgentEvent
import com.mine.mio.core.domain.tool.BackgroundResultSink
import com.mine.mio.core.domain.tool.JobCancelAction
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.RunOutputOrigin
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.generation.ImageCreationSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class MediaJobProviderRaceTest {
    @Test fun `Comfy提交返回之前完成仍向原插件静默分流一次`() = runBlocking {
        val flow = MutableStateFlow<List<ImageJob>>(emptyList())
        val service = object : ComfyImageJobs {
            override val jobs = flow
            override suspend fun submit(source: ImageCreationSource, args: JsonObject, owner: String,
                operation: String, offer: com.mine.mio.core.comfy.ComfyOffer?) = error("unused")
            override suspend fun get(id: String, owner: String) = flow.value.find { it.id == id && it.owner == owner }
            override suspend fun resume(id: String, owner: String) = Unit
            override suspend fun run() = Unit
        }
        val events = mutableListOf<AgentEvent>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val provider = MediaJobProvider(comfyImages = service, sink = BackgroundResultSink { events += it }, scope = scope)
            provider.awaitInitialSnapshots()
            flow.value = listOf(ImageJob("fast", "session:s", "已保存", image = "mio-image://v1/fast"))
            assertTrue(events.isEmpty())
            assertEquals(JobCancelAction.UNSUPPORTED, provider.jobs.value.single().cancelAction)
            val context = RunContext(outputOrigin = RunOutputOrigin("qq_bot", "run"))
            provider.trackSessionTask("fast", context, false, "generate_image_advanced")
            assertEquals(1, events.size)
            assertEquals(context, events.single().context)
            assertFalse(events.single().notify)
            assertEquals("generate_image_advanced", events.single().sourceTool)
            assertEquals("mio-image://v1/fast", events.single().artifacts.single().uri)
            flow.value = flow.value + ImageJob("old", "session:s", "已保存")
            provider.trackSessionTask("fast", context, false, "generate_image_advanced")
            assertEquals(1, events.size)
        } finally { scope.cancel() }
    }

    @Test fun `高级HTTP生图作业保留生产来源`() = runBlocking {
        val events = mutableListOf<AgentEvent>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val provider = MediaJobProvider(sink = BackgroundResultSink { events += it }, scope = scope)
            provider.startImageJob("image", "session", sourceTool = "generate_image_advanced") {
                ToolResultContent("ok", images = listOf("mio-image://v1/image"))
            }
            assertEquals("generate_image_advanced", events.single().sourceTool)
        } finally { scope.cancel() }
    }
}
