package com.mine.minechat.core.kernel

import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.domain.session.AgentConfigResolver
import com.mine.minechat.core.domain.workspace.WorkspaceRun
import com.mine.minechat.core.domain.workspace.WorkspaceSource
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.RunMode
import com.mine.minechat.core.model.RunSource
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.ToolCall
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class AutomationDeliveryConfigTest {
    @Test
    fun `delivery uses task resources on each step and leaves destination config intact`() = runTest {
        val taskConfig = SessionConfig(
            chatModelId = "task-model", presetId = "task-preset", localTools = listOf("task-tools"),
            workenvId = "task-workspace", knowledgeBaseId = "task-knowledge", imageModelId = "task-image",
        )
        val task = AutomationTask("task", "task-title", anchorType = "SESSION", anchorId = "s1",
            modelId = "task-model", presetId = "task-preset", toolGroups = taskConfig.localTools,
            resolvedConfig = AgentConfigResolver.builtin.copy(values = taskConfig))
        val opened = mutableListOf<Triple<String, SessionConfig, Boolean>>()
        val source = object : WorkspaceSource {
            override suspend fun open(sessionId: String, config: SessionConfig): WorkspaceRun? = error("expected run snapshot")
            override suspend fun openForRun(sessionId: String, config: SessionConfig, temporary: Boolean): WorkspaceRun? {
                opened += Triple(sessionId, config, temporary)
                return null
            }
        }
        val preset = TavernPreset(task.presetId, "Task preset", entries = listOf(
            PresetEntry(0, "main", content = "task-preset-content"),
            PresetEntry(1, "chatHistory", marker = true),
        ))
        val scripts = listOf(
            listOf(ChatStreamEvent.ToolCalls(listOf(ToolCall("call", "task_tool", JsonObject(emptyMap())))), ChatStreamEvent.Done()),
            listOf(ChatStreamEvent.TextDelta("done"), ChatStreamEvent.Done()),
        )
        val stack = buildTurnStack(backgroundScope, scripts, preset,
            StubToolCatalog(listOf(StubTool("task_tool", "task-tools"), StubTool("target_tool", "target-tools"))),
            workspaceSource = source, automationTask = task)
        val original = stack.sessions.rows.getValue("s1").copy(config = SessionConfig(
            chatModelId = "m1", runMode = RunMode.FLOW, flowId = "target-flow",
            workenvId = "target-workspace", localTools = listOf("target-tools"),
        ))
        stack.sessions.rows["s1"] = original
        stack.models.rows["task-model"] = stack.models.rows.getValue("m1").copy(id = "task-model", wireId = "task-wire")
        val run = stack.kernel.submit(TurnRequest.Send(
            "s1", listOf(ChatMessagePart.Text("[自动化] 标题")), source = RunSource.SCHEDULE, automationTaskId = task.id,
        ))
        runCurrent()
        stack.kernel.await(run)
        assertEquals(original, stack.sessions.rows["s1"])
        assertEquals(listOf(Triple("s1", taskConfig, true)), opened)
        assertEquals(listOf("task-wire", "task-wire"), stack.stream.requests.map { it.modelId })
        assertTrue(stack.stream.requests.first().messages.any { "task-preset-content" in it.texts })
        assertTrue(stack.stream.requests.all { it.tools.map { tool -> tool.name } == listOf("task_tool") })
        assertEquals(taskConfig, stack.dispatcher.lastIdentity?.runtimeConfig)
        assertEquals("s1", stack.presenter.persistReplies.single().sessionId)
        assertEquals("s1", stack.dispatcher.lastIdentity?.sessionId)
    }
}
