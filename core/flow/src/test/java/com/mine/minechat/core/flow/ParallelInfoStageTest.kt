package com.mine.minechat.core.flow

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.domain.repository.FlowExecutionRepository
import com.mine.minechat.core.model.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.*

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ParallelInfoStageTest {
    private class Records : FlowExecutionRepository {
        val tasks = linkedMapOf<String, FlowTaskExecution>()
        override fun observe(sessionId: String) = flowOf(emptyList<FlowExecution>())
        override suspend fun begin(execution: FlowExecution) {}
        override suspend fun node(runId: String, progress: FlowNodeProgress) {}
        override suspend fun task(runId: String, task: FlowTaskExecution) { tasks[task.id] = task }
        override suspend fun finish(runId: String, status: FlowExecutionStatus, error: String?) {}
        override suspend fun delete(runId: String) {}
    }

    private fun node(parallelism: Int = 4) = FlowNode(id = "n", name = "main", parallelism = parallelism,
        parallelTasks = List(4) { FlowInfoTask("t$it", "task$it", instruction = "extract $it") })

    private fun engine(
        node: FlowNode,
        stage: ParallelInfoStage,
        onProgress: suspend (FlowNodeProgress) -> Unit = {},
        runMain: (String?, List<FlowTaskExecution>) -> String,
    ): Pair<FlowEngine, FlowGraph> =
        FlowEngine(FlowCollabRunner { _, _, input, _, _, _, results -> runMain(input, results) },
            FlowHistorySource { _, _, _ -> emptyList() }, stage, onProgress) to
            FlowGraph(id = "g", name = "graph", nodes = listOf(node),
                edges = listOf(FlowEdge(FLOW_START, node.id), FlowEdge(node.id, FLOW_END)))

    @Test
    fun `four requests overlap and main waits for every result in configuration order`() = runTest {
        val records = Records()
        val gates = List(4) { CompletableDeferred<Unit>() }
        var started = 0
        var mainCalls = 0
        val stage = ParallelInfoStage("parent", records, FlowInfoRunner { task, _, _, _ ->
            started++
            gates[task.id.last().digitToInt()].await()
            FlowInfoOutput("output-${task.id}")
        })
        val phases = mutableListOf<FlowNodePhase>()
        val (engine, graph) = engine(node(), stage, onProgress = { phases += it.phase }) { input, results ->
            assertEquals(listOf(FlowNodePhase.PARALLEL, FlowNodePhase.MAIN), phases)
            mainCalls++
            assertEquals("question", input)
            formatInfoResults(results)
        }
        val job = async { engine.execute(graph, "session", "question", AgentLoopListener.None) }
        runCurrent()
        assertEquals(4, started)
        assertEquals(0, mainCalls)
        (3 downTo 1).forEach { gates[it].complete(Unit) }
        runCurrent()
        assertEquals(0, mainCalls)
        assertEquals(listOf(FlowNodePhase.PARALLEL), phases)
        gates[0].complete(Unit)
        val output = job.await()
        assertEquals(1, mainCalls)
        assertEquals(listOf(FlowNodePhase.PARALLEL, FlowNodePhase.MAIN, FlowNodePhase.DONE), phases)
        assertTrue(output.indexOf("output-t0") < output.indexOf("output-t3"))
        assertTrue(records.tasks.values.all { it.status == FlowExecutionStatus.SUCCEEDED })
        assertTrue(records.tasks.keys.all { it.startsWith("parent/n/") })
    }

    @Test
    fun `concurrency cap limits in flight requests`() = runTest {
        var active = 0
        var peak = 0
        val stage = ParallelInfoStage("parent", Records(), FlowInfoRunner { _, _, _, _ ->
            active++; peak = maxOf(peak, active)
            delay(50)
            active--
            FlowInfoOutput("ok")
        })
        stage.execute(node(2), emptyList(), "input")
        assertEquals(2, peak)
    }

    @Test
    fun `failure preserves successful siblings and never sends main request`() = runTest {
        val records = Records()
        val stage = ParallelInfoStage("parent", records, FlowInfoRunner { task, _, _, _ ->
            if (task.id == "t0") error("provider error")
            delay(100)
            FlowInfoOutput("kept")
        })
        var mainCalls = 0
        val (engine, graph) = engine(node(), stage) { _, _ -> mainCalls++; "unexpected" }
        assertFailsWith<FlowExecutionException> { engine.execute(graph, "s", "q", AgentLoopListener.None) }
        assertEquals(0, mainCalls)
        assertEquals(3, records.tasks.values.count { it.output == "kept" })
        assertEquals(1, records.tasks.values.count { it.status == FlowExecutionStatus.FAILED })
    }

    @Test
    fun `parent cancellation cancels queued and active tasks`() = runTest {
        val records = Records()
        val stage = ParallelInfoStage("parent", records, FlowInfoRunner { _, _, _, _ -> awaitCancellation() })
        val job = async { stage.execute(node(1), emptyList(), "input") }
        runCurrent()
        assertEquals(3, records.tasks.values.count { it.status == FlowExecutionStatus.QUEUED })
        job.cancelAndJoin()
        assertEquals(4, records.tasks.values.count { it.status == FlowExecutionStatus.CANCELLED })
    }

    @Test
    fun `timeout is failed rather than user cancellation`() = runTest {
        val records = Records()
        val stage = ParallelInfoStage("parent", records, FlowInfoRunner { _, _, _, _ -> awaitCancellation() })
        assertFailsWith<FlowExecutionException> { stage.execute(node(), emptyList(), "input") }
        assertTrue(records.tasks.values.all { it.status == FlowExecutionStatus.FAILED })
        assertEquals(300_000, testScheduler.currentTime)
    }

    @Test
    fun `result formatting contains task labels and every result`() {
        val result = FlowTaskExecution("t", "n", "facts", "q", output = "evidence")
        assertEquals("【并行信息提取结果】\n【facts】\nevidence", formatInfoResults(listOf(result)))
    }

    @Test
    fun `legacy input reference cannot move result text into user or exclude other tasks`() = runTest {
        val stage = ParallelInfoStage("r", Records(), FlowInfoRunner { task, _, _, _ -> FlowInfoOutput("result-${task.id}") })
        val (engine, graph) = engine(node().copy(input = "结合 {{info.task0.output}} 回答 {{flow.input}}"), stage) { input, results ->
            assertEquals("结合 【task0】 回答 你好", input)
            assertEquals(4, results.size)
            assertTrue(results.all { it.output.startsWith("result-") })
            "done"
        }
        assertEquals("done", engine.execute(graph, "s", "你好", AgentLoopListener.None))
    }
}
