package com.mine.minechat.core.runtime

import com.mine.minechat.core.domain.prompt.preset.DefaultPresetFactory
import com.mine.minechat.core.domain.session.*
import com.mine.minechat.core.domain.tool.*
import com.mine.minechat.core.model.*
import com.mine.minechat.core.runtime.AgentRuntimeFactoryTest.Companion.answers
import com.mine.minechat.core.runtime.AgentRuntimeFactoryTest.Companion.parts
import com.mine.minechat.core.runtime.AgentRuntimeFactoryTest.Fixture
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class InterventionRuntimeTest {
    private val imageTool = object : Tool {
        override val definition = ToolDefinition("generate_image", "draw", JsonObject(emptyMap()), ToolSource.LOCAL, "image")
        override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) = error("must use dispatcher")
    }

    @Test fun `free and flow execute ordered steps with real preset and typed images under one manual turn`() = runTest {
        val builtin = DefaultPresetFactory.createMinimal()
        val preset = builtin.copy(id = "step-preset", entries = builtin.entries.map {
            if (it.identifier == "main") it.copy(content = "ONLY_STEP_PRESET") else it
        })
        val lookupTool = object : Tool by imageTool {
            override val definition = imageTool.definition.copy(name = "search_knowledge", group = "knowledge")
            override suspend fun definitionFor(config: SessionConfig?) = definition
        }
        val image = ChatMessagePart.Image("file:///one.png")
        for (mode in RunMode.entries) {
            val calls = listOf(ChatStreamEvent.ToolCalls(listOf(ToolCall("call", "generate_image", JsonObject(emptyMap())))), ChatStreamEvent.Done())
            var toolsUsed = 0
            val lookupCalls = listOf(ChatStreamEvent.ToolCalls(listOf(ToolCall("lookup", "search_knowledge", JsonObject(emptyMap())))), ChatStreamEvent.Done())
            val f = Fixture(backgroundScope, listOf(lookupCalls) + answers("research-note") + listOf(calls) +
                answers("image-created", "candidate-table", "checked-table"), preset, tools = listOf(lookupTool, imageTool)) { name, identity ->
                assertEquals("s", identity.sessionId)
                assertEquals(setOf(name), identity.offeredToolNames)
                toolsUsed++
                if (name == "generate_image") ToolResultContent("ok", images = listOf(image.url))
                else ToolResultContent("project sources")
            }
            f.models.rows["drawing"] = f.models.rows.getValue("m").copy(id = "drawing", wireId = "step-model")
            f.models.rows["m"] = f.models.rows.getValue("m").copy(inputModalities = setOf(Modality.TEXT, Modality.IMAGE))
            val lookup = InterventionStep("lookup", presetId = preset.id,
                toolNames = setOf("search_knowledge"), requiredTools = setOf("search_knowledge"))
            val draw = InterventionStep("draw", "draw illustration", modelId = "drawing",
                toolNames = setOf("generate_image"), requiredTools = setOf("generate_image"))
            val polish = InterventionStep("polish", "proofread", context = StepContext.REPLY, updateReply = true)
            f.sessions.rows["s"] = f.sessions.rows.getValue("s").copy(config = SessionConfig(chatModelId = "m",
                runMode = mode, flowId = "g", runInterventions = listOf(
                    RunIntervention(RunPhase.BEFORE_MAIN, steps = listOf(lookup, draw)),
                    RunIntervention(RunPhase.BEFORE_COMMIT, steps = listOf(polish)))))
            val send = f.send.send(SendChat("s", NewChat("a", "m"), parts("user-table-request"), "request", null)) as SendChatResult.Accepted
            val run = requireNotNull(f.queries.awaitRun(send.runId))
            assertEquals(AgentRunView.State.COMPLETED, run.state, run.toString())
            assertEquals(2, toolsUsed)
            val requests = f.stream.requests
            assertEquals(6, requests.size)
            fun requestText(i: Int) = requests[i].messages.flatMap { it.texts }.joinToString("\n")
            val userText = requests[0].messages.filter { it.role == "user" }.flatMap { it.texts }.joinToString()
            assertTrue(userText.contains("user-table-request"))
            assertFalse(userText.contains("本步骤任务"))
            assertFalse(userText.contains("必须成功调用"))
            assertTrue(requestText(0).contains("ONLY_STEP_PRESET"))
            assertFalse(requestText(4).contains("ONLY_STEP_PRESET"))
            assertTrue(requestText(2).contains("research-note"))
            assertEquals("step-model", requests[2].modelId)
            assertTrue(requests[4].messages.flatMap { it.images }.any { it.url == image.url })
            assertTrue(requestText(5).contains("candidate-table"))
            assertFalse(requestText(5).contains("user-table-request"))
            assertEquals(parts("checked-table") + image, f.messages.rows.single { it.role == ChatRole.Assistant }.parts)
            assertEquals(listOf("s"), f.completedSessions)
        }
    }

    @Test fun `missing required invocation fails the step before main generation`() = runTest {
        val f = Fixture(backgroundScope, answers("I drew it"), tools = listOf(imageTool))
        val step = InterventionStep("draw", "draw", toolNames = setOf("generate_image"), requiredTools = setOf("generate_image"))
        f.sessions.rows["s"] = f.sessions.rows.getValue("s").copy(config = SessionConfig(chatModelId = "m",
            runInterventions = listOf(RunIntervention(RunPhase.BEFORE_MAIN, steps = listOf(step)))))
        val send = f.send.send(SendChat("s", NewChat("a", "m"), parts("draw"), "request", null)) as SendChatResult.Accepted
        assertEquals(AgentRunView.State.FAILED, f.queries.awaitRun(send.runId)?.state)
        assertEquals(1, f.stream.calls)
        assertTrue(f.completedSessions.isEmpty())
    }
}
