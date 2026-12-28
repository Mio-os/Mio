package com.mine.mio.feature.pets

import com.mine.mio.core.domain.session.AgentDisplayEvent
import com.mine.mio.core.domain.session.AgentLiveView
import com.mine.mio.core.domain.session.AgentOutputKind
import com.mine.mio.core.domain.session.AgentPresentation
import com.mine.mio.core.domain.session.AgentQueries
import com.mine.mio.core.domain.session.AgentRunView
import com.mine.mio.core.domain.session.HistoryRun
import com.mine.mio.core.domain.session.HistoryRuns
import com.mine.mio.core.domain.session.NewChat
import com.mine.mio.core.domain.session.SendChat
import com.mine.mio.core.domain.session.SendChatResult
import com.mine.mio.core.domain.session.SessionSendCommands
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.Goal
import com.mine.mio.core.model.PetBinding
import com.mine.mio.core.model.RunSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class PetTasksTest {
    private val assistant = Assistant(id = "assistant", name = "助手", avatar = "")
    private val run = AgentRunView("run", "bound", RunSource.USER, AgentRunView.State.COMPLETED, "reply", null)
    private val parts = listOf(ChatMessagePart.Text("第一段"), ChatMessagePart.Text("第二段"))
    private val replies = mapOf(
        "reply" to ChatMessage("reply", ChatRole.Assistant, parts),
        "user" to ChatMessage("user", ChatRole.User, parts),
        "empty" to ChatMessage("empty", ChatRole.Assistant, listOf(ChatMessagePart.Text(" "))),
    )
    private val submitted = mutableListOf<SendChat>()
    private val result = SendChatResult.Accepted("bound", "run", queued = true)
    private val sends = object : SessionSendCommands {
        override suspend fun create(input: NewChat): ChatSession = error("由既有发送入口创建")
        override suspend fun send(input: SendChat): SendChatResult {
            submitted += input
            return result
        }
    }
    private val queries = object : AgentQueries {
        override suspend fun run(runId: String) = run.takeIf { it.runId == runId }
        override suspend fun awaitRun(runId: String) = run(runId)
        override suspend fun timeline(sessionId: String) = emptyList<ChatMessage>()
    }
    private val live = MutableStateFlow(AgentLiveView("reply", AgentLiveView.Phase.TOOL_EXECUTING, null, null, "active"))
    private val presentation = object : AgentPresentation {
        override val events = emptyFlow<AgentDisplayEvent>()
        override fun running(sessionId: String) = flowOf(sessionId == "bound")
        override fun live(sessionId: String) = if (sessionId == "bound") live else flowOf(null)
        override fun observeGoal(sessionId: String) = MutableStateFlow<Goal?>(null)
    }
    private val history = HistoryRuns { id ->
        flowOf(if (id == "bound") {
            (1..7).map { HistoryRun("queued-$it", it.toLong(), "queued", "USER", null) } +
                HistoryRun("run", 8, "completed", "EXTERNAL", "reply")
        } else emptyList())
    }
    private val tasks = PetTasks(sends, presentation, history, queries, { replies[it] }, { listOf("欢迎") })

    @Test
    fun `existing session uses exact bound id and the normal queued result`() = runTest {
        val sent = tasks.send(PetBinding(assistant.id, "bound"), assistant, "你继续执行")
        assertEquals(result, sent)
        val request = submitted.single()
        assertEquals("bound", request.sessionId)
        assertEquals(assistant.id, request.newChat.assistantId)
        assertEquals(listOf(ChatMessagePart.Text("你继续执行")), request.parts)
        assertNull(request.greeting)
    }

    @Test
    fun `new session defers creation to normal send and supplies the assistant greeting`() = runTest {
        val binding = PetBinding(assistant.id, null)
        tasks.send(binding, assistant, "开始")
        tasks.send(binding, assistant, "再执行")

        assertNull(submitted.first().sessionId)
        assertEquals(listOf("欢迎"), submitted.first().greeting?.texts)
        assertNotEquals(submitted[0].requestId, submitted[1].requestId)
    }

    @Test
    fun `projection includes external runs and counts queue beyond the three recent cards`() = runTest {
        val state = tasks.observe("bound").first()

        assertEquals(PetActiveTask("active", PetProgress.Calling), state.active)
        assertEquals(7, state.queued)
        assertEquals(3, state.recent.size)
        assertEquals(PetReply("reply", "第一段\n第二段"), state.recent.first().reply)
    }

    @Test
    fun `terminal run clears even if its last live event still says calling`() = runTest {
        live.value = live.value.copy(runId = run.runId)
        assertNull(tasks.observe("bound").first().active)
    }

    @Test
    fun `request thinking tool response and actual confirmation follow the same run`() {
        val start = live.value.copy(phase = AgentLiveView.Phase.AWAITING_FIRST)
        val streaming = start.copy(phase = AgentLiveView.Phase.STREAMING)
        val stages = listOf(
            start,
            streaming.copy(output = AgentOutputKind.THINKING),
            streaming.copy(output = AgentOutputKind.TOOL),
            live.value.copy(awaitingConfirmation = true),
            live.value,
            live.value.copy(phase = AgentLiveView.Phase.AWAITING_ROUND),
            streaming.copy(output = AgentOutputKind.REPLY),
            streaming.copy(phase = AgentLiveView.Phase.COMPLETED, awaitingConfirmation = true),
        )
        assertEquals(listOf(
            PetProgress.Request, PetProgress.Thinking, PetProgress.Calling, PetProgress.Confirmation,
            PetProgress.Calling, PetProgress.Request, PetProgress.Replying, null,
        ), stages.map { it.toPetActiveTask()?.progress })
    }

    @Test
    fun `changing the session isolates tasks and reply identity follows terminal run`() = runTest {
        assertEquals(PetTasksSnapshot(), tasks.observe("other").first())
        assertEquals(run, tasks.await("run"))
        assertNull(tasks.await("other-run"))
        assertNull(tasks.reply("user"))
        assertNull(tasks.reply("empty"))
    }

    @Test
    fun `observe survives failing queries and reply reads without killing stream`() = runTest {
        val failingQueries = object : AgentQueries {
            override suspend fun run(runId: String): AgentRunView? = throw IllegalStateException("run 500")
            override suspend fun awaitRun(runId: String): AgentRunView? = null
            override suspend fun timeline(sessionId: String) = emptyList<ChatMessage>()
        }
        val failingHistory = HistoryRuns {
            flowOf(
                listOf(
                    HistoryRun("r-fail", 10L, "failed", "USER", "reply"),
                    HistoryRun("r-done", 9L, "completed", "USER", "reply"),
                ),
            )
        }
        val resilientTasks = PetTasks(
            sends = sends,
            presentation = presentation,
            history = failingHistory,
            queries = failingQueries,
            readMessage = { throw IllegalStateException("msg 500") },
            resolveGreetings = { emptyList() },
        )
        val snapshot = resilientTasks.observe("bound").first()
        assertEquals(2, snapshot.recent.size)
        assertNull(snapshot.recent[0].failure)
        assertNull(snapshot.recent[0].reply)
        assertEquals("r-fail", snapshot.recent[0].id)
    }
}
