package com.mine.mio.core.flow

import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.domain.lifecycle.FlowAfterContext
import com.mine.mio.core.domain.lifecycle.FlowAfterResult
import com.mine.mio.core.domain.lifecycle.FlowBeforeContext
import com.mine.mio.core.domain.lifecycle.FlowBeforeResult
import com.mine.mio.core.domain.lifecycle.FlowLifecycleHook
import com.mine.mio.core.domain.lifecycle.FlowLifecyclePipeline
import com.mine.mio.core.domain.lifecycle.FlowNodeAfterContext
import com.mine.mio.core.domain.lifecycle.FlowNodeAfterResult
import com.mine.mio.core.domain.lifecycle.FlowNodeBeforeResult
import com.mine.mio.core.domain.lifecycle.FlowNodeContext
import com.mine.mio.core.domain.lifecycle.TurnActivity
import com.mine.mio.core.model.FLOW_END
import com.mine.mio.core.model.FLOW_START
import com.mine.mio.core.model.FlowEdge
import com.mine.mio.core.model.FlowGraph
import com.mine.mio.core.model.FlowNode
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class FlowEngineLifecycleTest {

    @Test
    fun `flow hooks can transform input, skip nodes, override route, and report activity`() = runBlocking {
        val graph = FlowGraph(
            id = "g1",
            name = "Branching",
            nodes = listOf(
                FlowNode("router", "Router"),
                FlowNode("fast", "FastPath"),
                FlowNode("slow", "SlowPath"),
            ),
            edges = listOf(
                FlowEdge(FLOW_START, "router"),
                FlowEdge("router", "fast", route = "fast"),
                FlowEdge("router", "slow", route = "slow"),
                FlowEdge("fast", FLOW_END),
                FlowEdge("slow", FLOW_END),
            ),
        )
        val invokedNodes = mutableListOf<String>()
        val activities = mutableListOf<String>()
        val hook = object : FlowLifecycleHook {
            override val id = "plugin.router"
            override suspend fun beforeFlow(context: FlowBeforeContext) =
                FlowBeforeResult.Continue(userInput = "enriched:${context.userInput}", overrideInput = true)

            override suspend fun beforeNode(context: FlowNodeContext): FlowNodeBeforeResult {
                context.reportActivity(TurnActivity(id, "BEFORE_NODE", "预处理:${context.node.name}"))
                return if (context.node.id == "router") FlowNodeBeforeResult.SkipNode("router-skipped")
                else FlowNodeBeforeResult.PASS
            }

            override suspend fun afterNode(context: FlowNodeAfterContext): FlowNodeAfterResult =
                if (context.node.id == "router") FlowNodeAfterResult(overrideRoute = "fast")
                else FlowNodeAfterResult.PASS

            override suspend fun afterFlow(context: FlowAfterContext) =
                FlowAfterResult(finalOutput = "${context.finalOutput}|post")
        }
        val listener = object : AgentLoopListener {
            override fun onActivityStarted(hookId: String, stage: String, label: String) {
                activities += "start:$hookId:$label"
            }
            override fun onActivityEnded(hookId: String, stage: String) {
                activities += "end:$hookId:$stage"
            }
        }
        val engine = FlowEngine(
            collab = { node, _, input, _, _, _, _ ->
                invokedNodes += "${node.id}:$input"
                "done:${node.id}"
            },
            historySource = { _, _, _ -> emptyList() },
            lifecycle = FlowLifecyclePipeline(listOf(hook)),
            runId = "run-1",
        )

        val result = engine.execute(graph, "s1", "hello", listener)
        assertEquals("done:fast|post", result)
        assertEquals(listOf("fast:router-skipped"), invokedNodes)
        assertEquals(
            listOf(
                "start:plugin.router:预处理:Router",
                "end:plugin.router:BEFORE_NODE",
                "start:plugin.router:预处理:FastPath",
                "end:plugin.router:BEFORE_NODE",
            ),
            activities,
        )
    }

    @Test
    fun `beforeFlow short-circuit bypasses all nodes and still runs afterFlow`() = runBlocking {
        val graph = FlowGraph(
            id = "g2",
            name = "Simple",
            nodes = listOf(FlowNode("n1", "Only")),
            edges = listOf(FlowEdge(FLOW_START, "n1"), FlowEdge("n1", FLOW_END)),
        )
        var ran = false
        val hook = object : FlowLifecycleHook {
            override val id = "cache"
            override suspend fun beforeFlow(context: FlowBeforeContext) = FlowBeforeResult.ShortCircuit("cached")
            override suspend fun afterFlow(context: FlowAfterContext) = FlowAfterResult("${context.finalOutput}-checked")
        }
        val engine = FlowEngine(
            collab = { _, _, _, _, _, _, _ -> ran = true; "never" },
            historySource = { _, _, _ -> emptyList() },
            lifecycle = FlowLifecyclePipeline(listOf(hook)),
            runId = "run-2",
        )
        assertEquals("cached-checked", engine.execute(graph, "s1", "q", AgentLoopListener.None))
        assertEquals(false, ran)
    }
}
