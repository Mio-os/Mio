package com.mine.minechat.core.model

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FlowExecutionTest {
    @Test
    fun `existing graph payload remains sequential`() {
        val node = Json.decodeFromString(FlowNode.serializer(), """{"id":"n","name":"old"}""")
        assertTrue(node.parallelTasks.isEmpty())
        assertEquals(4, node.parallelism)
    }

    @Test
    fun `execution snapshot preserves configuration results and failure details`() {
        val run = FlowExecution("r", "s", "reply", FlowGraph(name = "graph", nodes = listOf(
            FlowNode("n", "node", parallelTasks = listOf(FlowInfoTask("t", "facts", instruction = "extract")))
        )), "question", 1, FlowExecutionStatus.FAILED,
            tasks = listOf(FlowTaskExecution("t", "n", "facts", "input", FlowExecutionStatus.SUCCEEDED,
                output = "answer", details = "tool evidence", inputTokens = 12, outputTokens = 5)), error = "failed")
        val json = Json.encodeToString(FlowExecution.serializer(), run)
        assertEquals(run, Json.decodeFromString(FlowExecution.serializer(), json))
    }
}
