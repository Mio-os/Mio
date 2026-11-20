package com.mine.minechat.core.agent.orchestrate

import com.mine.minechat.core.model.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class MainRunInterventionTest {
    @Test fun `actions use selected structured values across both phases`() = runBlocking {
        fun ref(key: String) = buildJsonObject { put("value", "\$$key") }
        val calls = mutableListOf<String>()
        val stages = listOf(
            RunIntervention(RunPhase.BEFORE_MAIN, listOf(
                RunActionBinding("lookup", "hits", ref("run.input")),
                RunActionBinding("render", "table", ref("hits")),
            ), listOf("table")),
            RunIntervention(RunPhase.BEFORE_COMMIT, listOf(RunActionBinding("format", "final", ref("run.reply"))), result = "final"),
        )
        val runtime = MainRunIntervention(stages, listOf(ChatMessagePart.Text("find"))) { binding, args ->
            calls += binding.action
            when (binding.action) {
                "lookup" -> { assertEquals(JsonPrimitive("find"), args["value"]); ActionValue.tool(ToolResultContent("[1,2]")) }
                "render" -> { assertTrue(args["value"] is JsonArray); ActionValue.parts(listOf(ChatMessagePart.Text("table"))) }
                else -> { assertEquals(JsonPrimitive("draft"), args["value"]); ActionValue.parts(listOf(ChatMessagePart.Text("answer"))) }
            }
        }
        assertNull(runtime.begin())
        assertEquals(listOf(ChatMessagePart.Text("table")), runtime.materials)
        assertEquals(listOf(ChatMessagePart.Text("answer")), runtime.finish(listOf(ChatMessagePart.Text("draft"))))
        assertEquals(listOf("lookup", "render", "format"), calls)
    }

    @Test fun `later and disabled outputs cannot be selected`() {
        val stage = RunIntervention(RunPhase.BEFORE_MAIN, listOf(
            RunActionBinding("lookup", "hits", enabled = false),
            RunActionBinding("read", "text", buildJsonObject { put("rows", "\$hits") }),
        ))
        assertThrows(IllegalArgumentException::class.java) { listOf(stage).validateInterventions() }
        assertThrows(IllegalArgumentException::class.java) { listOf(stage.copy(actions = emptyList(), result = "run.reply")).validateInterventions() }
    }
}
