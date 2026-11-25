package com.mine.mio.core.kernel

import com.mine.mio.core.agent.TurnExecutor
import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.RunOutputOrigin
import com.mine.mio.core.model.RunOutputArtifact
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class KernelDeliveryEventsTest {
    @Test
    fun `saturated delta stream cannot drop completed outputs or their terminal`() = runTest {
        val kernel = AgentKernel(backgroundScope)
        val localBlocked = CompletableDeferred<Unit>()
        val deliveryBlocked = CompletableDeferred<Unit>()
        val local = mutableListOf<KernelEvent>()
        val delivered = mutableListOf<KernelEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            kernel.events.collect { event ->
                local += event
                if (event is KernelEvent.TurnStarted) localBlocked.await()
            }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            kernel.deliveryEvents.collect { event ->
                delivered += event
                if (event is KernelEvent.TurnStarted) deliveryBlocked.await()
            }
        }
        kernel.executor = TurnExecutor { _, listener ->
            listener.onTurnStart(1)
            repeat(300) { index -> listener.onTextDelta("delta-$index") }
            repeat(180) { index -> listener.onOutputReady("body-$index") }
            listener.onResult("reply")
        }
        val origin = RunOutputOrigin("qq_bot", "request")
        val id = kernel.submit(TurnRequest.Send("s", emptyList(), context = RunContext(outputOrigin = origin)))
        assertEquals(RunState.COMPLETED, kernel.awaitRun(id)?.state, "slow delivery must not block execution")
        runCurrent()
        assertEquals(listOf<KernelEvent>(KernelEvent.TurnStarted("s", id)), delivered)
        localBlocked.complete(Unit)
        deliveryBlocked.complete(Unit)
        runCurrent()
        val output = delivered.filterIsInstance<KernelEvent.OutputReady>()
        assertEquals((0 until 180).map { "body-$it" }, output.map { it.text })
        assertEquals((1..180).map { "${id.value}/output/$it" }, output.map { it.outputId })
        assertTrue(output.all { it.origin == origin })
        assertEquals("completed", (delivered.last() as KernelEvent.TurnEnded).reason)
        assertEquals(182, delivered.size)
        assertTrue(local.none { it is KernelEvent.OutputReady }, "test actually saturated the original lossy buffer")
    }

    @Test
    fun `delivery broadcast closes its pending queue with kernel scope`() = runTest {
        val owner = CoroutineScope(coroutineContext + Job())
        val signals = KernelRunSignals(owner)
        val first = mutableListOf<KernelEvent>()
        val second = mutableListOf<KernelEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { signals.deliveryEvents.collect { first += it } }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { signals.deliveryEvents.collect { second += it } }
        val failure = KernelEvent.TurnFailed("s", "failure", RunId("r"))
        signals.emit(failure)
        runCurrent()
        assertEquals(listOf<KernelEvent>(failure), first)
        assertEquals(first, second)
        owner.cancel()
        runCurrent()
        signals.emit(KernelEvent.OutputReady("s", RunId("r"), "late", "late"))
        runCurrent()
        assertEquals(listOf<KernelEvent>(failure), first)
        assertEquals(first, second)
    }

    @Test
    fun `background media shares body ordering and remains deliverable after original run ends`() = runTest {
        val kernel = AgentKernel(backgroundScope)
        val release = CompletableDeferred<Unit>()
        val delivered = mutableListOf<KernelEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            kernel.deliveryEvents.collect { event ->
                delivered += event
                if (event is KernelEvent.TurnStarted) release.await()
            }
        }
        val origin = RunOutputOrigin("qq_bot", "original")
        fun media(run: RunId, job: String) = KernelEvent.OutputReady("s", run, "job:$job", artifacts =
            listOf(RunOutputArtifact("image", "file:///$job.png", "generate_image_advanced")), origin = origin)
        kernel.executor = TurnExecutor { _, listener ->
            listener.onTurnStart(1)
            listener.onOutputReady("first")
            kernel.publishOutput(media(RunId(checkNotNull(listener.executionId)), "fast"))
            listener.onOutputReady("second")
        }
        val run = kernel.submit(TurnRequest.Send("s", emptyList(), context = RunContext(outputOrigin = origin)))
        kernel.awaitRun(run)
        kernel.publishOutput(media(run, "late"))
        release.complete(Unit)
        runCurrent()
        assertEquals(listOf("start", "first", "job:fast", "second", "end", "job:late"), delivered.map { event ->
            when (event) {
                is KernelEvent.TurnStarted -> "start"
                is KernelEvent.TurnEnded -> "end"
                is KernelEvent.OutputReady -> event.text.ifEmpty { event.outputId }
                else -> error("unexpected ${event::class.simpleName}")
            }
        })
    }
}
