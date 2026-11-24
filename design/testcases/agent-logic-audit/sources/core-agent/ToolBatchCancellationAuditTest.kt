package com.mine.mio.core.agent.runtime

import com.mine.mio.core.domain.tool.ToolDispatcher
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.GenerationStatsCollector
import com.mine.mio.core.model.ToolCall
import com.mine.mio.core.model.ToolResultContent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Audit: cancellation of a later tool must retain an already completed write's receipt. */
class ToolBatchCancellationAuditTest {
    @Test
    fun `completed write remains completed when the next tool is cancelled`() = runTest {
        val secondStarted = CompletableDeferred<Unit>()
        var writes = 0
        val dispatcher = object : ToolDispatcher {
            override suspend fun dispatch(
                name: String, arguments: JsonObject, identity: TurnIdentity, callId: String?,
            ): ToolResultContent {
                if (name == "workenv_write_file") {
                    writes++
                    return ToolResultContent("written once")
                }
                secondStarted.complete(Unit)
                awaitCancellation()
            }
        }
        val calls = listOf("workenv_write_file", "wait_for_job").map {
            ToolCall("id-$it", it, JsonObject(emptyMap()))
        }
        val parts = calls.map { ChatMessagePart.Tool(it.name, running = true) }
            .toMutableList<ChatMessagePart>()
        val job = launch {
            runToolRound(dispatcher, calls, TurnIdentity("session"), parts, GenerationStatsCollector(), 1, {})
        }
        secondStarted.await()
        job.cancelAndJoin()

        val saved = finalParts(markInterruptedTools(parts)).filterIsInstance<ChatMessagePart.Tool>()
        assertEquals(1, writes)
        assertEquals("written once", saved.first().content,
            "The successful write must not be persisted as an unexecuted/interrupted tool")
        assertEquals("id-workenv_write_file", saved.first().toolCallId)
        assertEquals(INTERRUPTED_TOOL_RESULT, saved.last().content)
    }
}
