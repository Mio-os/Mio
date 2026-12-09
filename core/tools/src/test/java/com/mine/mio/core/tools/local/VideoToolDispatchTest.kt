package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.generation.*
import com.mine.mio.core.domain.session.AgentConfigResolver
import com.mine.mio.core.domain.tool.*
import com.mine.mio.core.model.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class VideoToolDispatchTest {
    @Test fun chatAndFlowUseTheirOwnBindingsAndReceipts() = runBlocking {
        val assistant = Assistant("a", "assistant", "")
        val sessions = ImageGenToolTest.FakeSessionRepo(
            ChatSession(id = "session", title = "test", assistantId = "a", config = SessionConfig(videoProfileId = "chat-video")),
        )
        val selection = ChatSelection(ImageGenToolTest.FakeSelectionStore(StartupSnapshot(assistantId = "a")), sessions)
        val calls = mutableMapOf<String, VideoTask>()
        val service = object : VideoGenerationService {
            override val tasks get() = flowOf(calls.values.toList())
            override fun observe(id: String) = flowOf(calls.values.firstOrNull { it.id == id })
            override suspend fun submit(profileId: String, prompt: String, owner: String, operation: String): VideoTask {
                require(profileId.isNotBlank())
                return calls.getOrPut(operation) {
                    VideoTask("task-${calls.size}", owner, prompt, profileId, VideoPhase.PENDING, "", 0, 0)
                }
            }
            override suspend fun find(id: String, owner: String) = calls.values.firstOrNull { it.id == id && it.owner == owner }
            override suspend fun resume(id: String) = Unit
            override suspend fun stopTracking(id: String) = Unit
            override suspend fun removeWork(id: String) = Unit
            override fun file(task: VideoTask) = null
        }
        val (submit, query) = videoGenerationTools(selection, ImageGenToolTest.FakeAssistantRepo(assistant), sessions, service,
            mediaJobs = MediaJobProvider())
        val args = buildJsonObject { put("prompt", "海浪") }
        val chat = ToolCallContext(submit, submit.definition.name, args, "session", replyId = "reply", callId = "call_0", toolRound = 0)
        val flow = chat.copy(flowTaskId = "run/node/main", workspaceConfig = AgentConfigResolver.forDelegation(
            SessionConfig(videoProfileId = "node-video", advancedImageProfileId = "wrong", presetId = "preset")))
        for (context in listOf(chat, flow, flow, flow.copy(toolRound = 1))) {
            val receipt = submit.invoke(args, context)
            assertFalse(receipt.isError, receipt.text)
            val json = Json.parseToJsonElement(receipt.text).jsonObject
            assertEquals("pending", json.getValue("status").jsonPrimitive.content)
            assertFalse("work" in json)
            assertTrue(receipt.artifacts.isEmpty())
            val lookup = buildJsonObject { put("task_id", json.getValue("task_id")) }
            assertFalse(query.invoke(lookup, context).isError)
            assertTrue(query.invoke(lookup, context.copy(sessionId = "other")).isError)
        }
        assertEquals(listOf("chat-video", "node-video", "node-video"), calls.values.map { it.profileName })
        assertTrue(submit.invoke(args, chat.copy(workspaceConfig = SessionConfig(advancedImageProfileId = "wrong"))).isError)
        assertTrue(submit.invoke(buildJsonObject { put("prompt", 1) }, chat).isError)
        val first = calls.entries.first()
        calls[first.key] = first.value.copy(phase = VideoPhase.DONE)
        val done = query.invoke(buildJsonObject { put("task_id", first.value.id) }, chat)
        assertEquals(listOf(RunOutputArtifact("video", "mio-video://v1/${first.value.id}", "generate_video")), done.artifacts)
        assertTrue(done.images.isEmpty())
    }
}
