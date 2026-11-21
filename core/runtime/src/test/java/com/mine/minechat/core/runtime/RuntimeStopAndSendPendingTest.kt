package com.mine.minechat.core.runtime

import com.mine.minechat.core.agent.TurnExecutor
import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.agent.inboxRowId
import com.mine.minechat.core.domain.session.AgentRunView
import com.mine.minechat.core.domain.session.NewChat
import com.mine.minechat.core.domain.session.SendChat
import com.mine.minechat.core.domain.session.SendChatResult
import com.mine.minechat.core.domain.session.SubagentSettlement
import com.mine.minechat.core.domain.tool.AgentEvent
import com.mine.minechat.core.kernel.RunId
import com.mine.minechat.core.kernel.RunState
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.Modality
import com.mine.minechat.core.model.ReceiptPlacement
import com.mine.minechat.core.model.RunContext
import com.mine.minechat.core.model.RunSource
import com.mine.minechat.core.model.ToolCall
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.runtime.AgentRuntimeFactoryTest.Companion.answers
import com.mine.minechat.core.runtime.AgentRuntimeFactoryTest.Companion.parts
import com.mine.minechat.core.runtime.AgentRuntimeFactoryTest.Fixture
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

@OptIn(ExperimentalCoroutinesApi::class)
class RuntimeStopAndSendPendingTest {
    @Test
    fun `selected C waits for cancelled A to exit and runs once before its late receipt and B`(@TempDir dir: File) = runTest {
        withParent("C reply", "R reply", "B reply") {
            val model = f.models.rows.getValue("m")
            f.models.rows["m"] = model.copy(inputModalities = setOf(Modality.TEXT, Modality.IMAGE))
            val b = enqueue(parts("B"))
            val document = File(dir, "note.txt").apply { writeText("attached note") }
            val selected = listOf(ChatMessagePart.Text("C"), ChatMessagePart.Image("file:///image.png"),
                ChatMessagePart.Document(document.toPath().toUri().toString(), document.name))
            val c = enqueue(selected)
            assertTrue(choose(c))
            runCurrent()
            assertTrue(cleaning.isCompleted)
            deliverReceipt()
            runCurrent()
            assertFalse(choose(c))
            assertFalse(choose(b))
            assertFalse(f.commands.promote("s", c))
            assertFalse(f.commands.removePending("s", c))
            assertNull(f.commands.takePending("s", c))
            assertEquals(parent, f.runtime.kernel.observe("s").value.activeRunId)
            assertEquals(2, f.stream.calls)
            assertTrue(f.messages.rows.none { it.parts == selected })

            val owners = mutableListOf<RunId>()
            var staleAccepted: Boolean? = null
            var parentAtFirstRequest: RunState? = null
            f.stream.onRequest = { step ->
                owners += requireNotNull(f.runtime.kernel.observe("s").value.activeRunId)
                if (step == 3) {
                    parentAtFirstRequest = f.runtime.kernel.getRun(parent)?.state
                    staleAccepted = choose(b)
                }
            }
            exit.complete(Unit)
            runCurrent()

            assertEquals(RunState.CANCELLED, parentAtFirstRequest)
            assertEquals(false, staleAccepted)
            assertEquals(3, owners.distinct().size)
            assertTrue(parent !in owners)
            val runs = owners.map { requireNotNull(f.runtime.kernel.getRun(it)) }
            assertEquals(listOf(RunSource.USER, RunSource.SUBAGENT, RunSource.USER), runs.map { it.source })
            assertTrue(runs.all { it.state == RunState.COMPLETED })
            assertEquals(5, f.stream.calls)
            val request = f.stream.requests[2].messages
            assertTrue(request.last().texts.any { it.startsWith("C\n") && "attached note" in it })
            assertEquals(listOf("file:///image.png"), request.last().images.map { it.url })
            assertTrue(request.none { "R" in it.texts || "B" in it.texts })
            assertEquals(listOf("R"), f.stream.requests[3].messages.last().texts)
            assertEquals(listOf("B"), f.stream.requests[4].messages.last().texts)
            val userRows = f.messages.rows.filter { it.role == ChatRole.User }
            assertEquals(listOf(parts("A"), selected, parts("R"), parts("B")), userRows.map { it.parts })
            assertEquals(inboxRowId(c), userRows[1].id)
            assertEquals(ReceiptPlacement.NEW_RUN, userRows[2].receiptPlacement)
            assertTrue(f.commands.pending("s").first().isEmpty())
        }
    }

    @Test
    fun `receipt claimed by A before cancellation is released for delivery after C`() = runTest {
        withParent("C reply", "R reply") {
            val c = enqueue(parts("C"))
            val r = deliverReceipt()
            val inbox = f.runtime.kernel.inboxFor("s")
            // 固定在回执已领、消息行未确认的窗口。
            assertEquals(listOf(r), inbox.claimReceipts(context = context).map { it.id })
            assertTrue(inbox.pending.value.none { it.id == r })
            assertTrue(choose(c))
            exit.complete(Unit)
            runCurrent()
            val rows = f.messages.rows.filter { it.role == ChatRole.User }
            assertEquals(listOf(parts("A"), parts("C"), parts("R")), rows.map { it.parts })
            assertEquals(ReceiptPlacement.NEW_RUN, rows.last().receiptPlacement)
            assertEquals(RunState.CANCELLED, f.runtime.kernel.getRun(parent)?.state)
            assertEquals(4, f.stream.calls)
            assertTrue(inbox.pending.value.isEmpty())
        }
    }

    @Test
    fun `competing selections accept one click and deliver the loser once in normal order`() = runTest {
        withParent("first reply", "next reply") {
            val ids = listOf(enqueue(parts("B")), enqueue(parts("C")))
            val accepted = coroutineScope {
                val start = CompletableDeferred<Unit>()
                val clicks = ids.map { id ->
                    async(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
                        start.await()
                        choose(id)
                    }
                }
                start.complete(Unit)
                clicks.awaitAll()
            }
            assertEquals(1, accepted.count { it })
            val winner = ids[accepted.indexOf(true)]
            val loser = ids[accepted.indexOf(false)]
            exit.complete(Unit)
            runCurrent()
            val delivered = f.messages.rows.filter { it.role == ChatRole.User }.drop(1)
            assertEquals(listOf(winner, loser).map(::inboxRowId), delivered.map { it.id })
            assertEquals(4, f.stream.calls)
        }
    }

    @Test
    fun `selected prepared user send keeps its original run reply and waiting caller`() = runTest {
        withParent("C reply", "B reply") {
            enqueue(parts("B"))
            val request = SendChat("s", NewChat("a", "m"), parts("C"), "prepared-C")
            val sent = f.send.send(request) as SendChatResult.Accepted
            val waiting = async(start = CoroutineStart.UNDISPATCHED) { f.queries.awaitRun(sent.runId) }
            assertTrue(sent.queued)
            val c = f.commands.pending("s").first().single { it.parts == request.parts }.id
            assertTrue(choose(c))
            runCurrent()
            assertFalse(waiting.isCompleted)
            exit.complete(Unit)
            runCurrent()
            val result = requireNotNull(waiting.await())
            assertEquals(AgentRunView.State.COMPLETED, result.state)
            assertEquals(request.requestId, result.resultMessageId)
            val rows = f.messages.rows
            assertEquals(listOf(parts("A"), request.parts, parts("B")), rows.filter { it.role == ChatRole.User }.map { it.parts })
            assertEquals(request.parts, rows.single { it.id == request.messageId }.parts)
            assertEquals(request.messageId, rows.single { it.id == request.requestId }.parentId)
            assertEquals(3, f.runtime.kernel.runs().size)
        }
    }

    @Test
    fun `removed promoted external receipt and stale run targets do not stop A`() = runTest {
        withParent {
            val removed = enqueue(parts("removed"))
            assertTrue(f.commands.removePending("s", removed))
            assertFalse(choose(removed))
            val promoted = enqueue(parts("guide"))
            assertTrue(f.commands.promote("s", promoted))
            assertFalse(choose(promoted))
            assertTrue(f.commands.removePending("s", promoted))
            f.commands.submitExternal("s", parts("external"))
            val external = f.commands.pending("s").first().single().id
            assertFalse(choose(external))
            val valid = enqueue(parts("C"))
            assertFalse(f.commands.stopAndSendPending("s", "expired-run", valid))
            assertFalse(f.commands.stopAndSendPending("other", parent.value, valid))
            val receipt = deliverReceipt()
            assertFalse(choose(receipt))
            assertFalse(cleaning.isCompleted)
            assertEquals(RunState.RUNNING, f.runtime.kernel.getRun(parent)?.state)
            assertFalse(f.commands.held("s"))
            f.commands.stopSession("s")
        }
    }

    @Test
    fun `manual Stop during cleanup cancels the reservation and keeps the original queue`() = runTest {
        withParent {
            val b = enqueue(parts("B"))
            val c = enqueue(parts("C"))
            assertTrue(choose(c))
            runCurrent()
            assertTrue(cleaning.isCompleted)
            f.commands.stopSession("s")
            assertFalse(choose(c))
            val r = deliverReceipt()
            exit.complete(Unit)
            runCurrent()
            assertEquals(listOf(b, c, r), f.commands.pending("s").first().map { it.id })
            assertEquals(RunState.CANCELLED, f.runtime.kernel.getRun(parent)?.state)
            assertNull(f.runtime.kernel.observe("s").value.activeRunId)
            assertTrue(f.commands.held("s"))
            assertEquals(2, f.stream.calls)
        }
    }

    @Test
    fun `executor disappearing before launch leaves selected C behind B`() = runTest {
        withParent {
            val b = enqueue(parts("B"))
            val c = enqueue(parts("C"))
            assertTrue(choose(c))
            runCurrent()
            assertTrue(cleaning.isCompleted)
            f.runtime.kernel.executor = null
            exit.complete(Unit)
            runCurrent()
            assertEquals(listOf(b, c), f.commands.pending("s").first().map { it.id })
            assertEquals(RunState.CANCELLED, f.runtime.kernel.runs().single().state)
            assertEquals(2, f.stream.calls)
        }
    }

    private class Parent(
        val f: Fixture, val parent: RunId, val context: RunContext,
        val cleaning: CompletableDeferred<Unit>, val exit: CompletableDeferred<Unit>,
    ) {
        fun choose(id: String) = f.commands.stopAndSendPending("s", parent.value, id)

        suspend fun enqueue(input: List<ChatMessagePart>): String {
            assertTrue(f.commands.enqueue("s", input))
            return f.commands.pending("s").first().single { it.parts == input }.id
        }

        fun deliverReceipt(): String {
            val event = AgentEvent("child", "s", AgentEvent.Kind.FINISHED, "R", AgentEvent.Source.SUBAGENT,
                context = context.continuation())
            f.runtime.kernel.postSubagentReceipt(event, "execution")
            return SubagentSettlement.receiptId(event.jobId, "execution")
        }
    }

    private suspend fun TestScope.withParent(vararg replies: String, test: suspend Parent.() -> Unit) {
        val tool = ToolCall("spawn", "agent_run", JsonObject(emptyMap()))
        val scripts = listOf(listOf(ChatStreamEvent.ToolCalls(listOf(tool)), ChatStreamEvent.Done())) +
            answers("等待子任务", *replies)
        lateinit var context: RunContext
        val f = Fixture(backgroundScope, scripts, dispatchTool = { _, identity ->
            context = identity.context
            ToolResultContent("已派出", requiredReceiptId = SubagentSettlement.receiptId("child", "execution"))
        })
        val kernel = f.runtime.awaitReady()
        val executor = requireNotNull(kernel.executor)
        val cleaning = CompletableDeferred<Unit>()
        val exit = CompletableDeferred<Unit>()
        // 真实父任务等必需回执；仅在退出 finally 中加闸，以分别观测取消、清理和下轮启动。
        kernel.executor = TurnExecutor { request, listener ->
            try {
                executor.execute(request, listener)
            } finally {
                if (request is TurnRequest.Send && request.input == parts("A")) withContext(NonCancellable) {
                    cleaning.complete(Unit)
                    exit.await()
                }
            }
        }
        val sent = f.send.send(SendChat("s", NewChat("a", "m"), parts("A"), "parent-A")) as SendChatResult.Accepted
        try {
            runCurrent()
            val parent = RunId(requireNotNull(RuntimePresentation(f.runtime).live("s").first()?.runId))
            assertEquals(sent.runId, parent.value)
            assertEquals(2, f.stream.calls)
            assertFalse(cleaning.isCompleted)
            assertEquals(RunState.RUNNING, kernel.getRun(parent)?.state)
            Parent(f, parent, context, cleaning, exit).test()
        } finally {
            exit.complete(Unit)
        }
    }
}
