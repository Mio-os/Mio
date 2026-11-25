package com.mine.mio.core.kernel

import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.agent.AgentRunResult
import com.mine.mio.core.agent.AgentStatus
import com.mine.mio.core.agent.TurnExecutor
import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.domain.session.SessionTurnRequest
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.RunOutputArtifact
import com.mine.mio.core.model.RunOutputOrigin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class KernelOutputReadyTest {
    private val origin = RunOutputOrigin("qq_bot", "request-1")
    private val context = RunContext(outputOrigin = origin)

    @Test
    fun `output identities are run-scoped and terminal never repeats delivered batches`() = runTest {
        val kernel = AgentKernel(backgroundScope)
        val events = mutableListOf<KernelEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { kernel.events.collect { events += it } }
        lateinit var listener: AgentLoopListener
        val image = RunOutputArtifact("image", "file:///image.png", "generate_image")
        kernel.executor = TurnExecutor { _, progress ->
            listener = progress
            progress.onTurnStart(1)
            progress.onTextDelta("first")
            progress.onThinkingDelta("private thought")
            progress.onOutputReady("first")
            progress.onOutputReady(artifacts = listOf(image))
            progress.onOutputReady("second")
            progress.onOutputReady("  ")
            progress.onPartsSnapshot(listOf(ChatMessagePart.Text("first"), ChatMessagePart.Image(image.reference),
                ChatMessagePart.Text("second")))
            progress.onResult("reply")
            progress.onCompleted(AgentRunResult(AgentStatus.COMPLETED, 2))
        }
        val run = kernel.submit(TurnRequest.Send("s", emptyList(), context = context))
        assertEquals(RunState.COMPLETED, kernel.awaitRun(run)?.state)
        listener.onOutputReady("late")
        val output = events.filterIsInstance<KernelEvent.OutputReady>()
        assertEquals(listOf("first", "", "second"), output.map { it.text })
        assertEquals(listOf(emptyList(), listOf(image), emptyList()), output.map { it.artifacts })
        assertEquals((1..3).map { "${run.value}/output/$it" }, output.map { it.outputId })
        assertEquals(listOf(origin, origin, origin), output.map { it.origin })
        assertEquals(1, events.filterIsInstance<KernelEvent.TurnEnded>().size)
        assertEquals("completed", (events.last() as KernelEvent.TurnEnded).reason)

        val secondRun = kernel.submit(TurnRequest.Send("s", emptyList(), context = context))
        kernel.awaitRun(secondRun)
        val all = events.filterIsInstance<KernelEvent.OutputReady>()
        assertEquals(6, all.map { it.outputId }.toSet().size)
        assertEquals("${secondRun.value}/output/1", all[3].outputId)
    }

    @Test
    fun `direct committed result output precedes terminal and delegated child loses external origin`() = runTest {
        val kernel = AgentKernel(backgroundScope)
        val events = mutableListOf<KernelEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { kernel.events.collect { events += it } }
        kernel.executor = TurnExecutor { _, listener ->
            listener.onTurnStart(1)
            listener.afterTerminal { status ->
                if (status == AgentStatus.COMPLETED) listener.onOutputReady("direct result")
            }
        }
        val run = kernel.submit(TurnRequest.Send("s", emptyList(), context = context))
        kernel.awaitRun(run)
        assertEquals(origin, events.filterIsInstance<KernelEvent.OutputReady>().single().origin)
        assertEquals(listOf(KernelEvent.OutputReady::class, KernelEvent.TurnEnded::class), events.takeLast(2).map { it::class })

        val child = kernel.submit(TurnRequest.Subagent("child", SessionTurnRequest("child", emptyList(), context = context)))
        kernel.awaitRun(child)
        val childOutput = events.filterIsInstance<KernelEvent.OutputReady>().last()
        assertEquals(child, childOutput.runId)
        assertNull(childOutput.origin)
    }
}
