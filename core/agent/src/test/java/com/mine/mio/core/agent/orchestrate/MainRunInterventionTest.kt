package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.model.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class MainRunInterventionTest {
    @Test fun `unknown legacy action fields decode cleanly without crashing`() {
        val raw = """{"phase":"BEFORE_MAIN","actions":[{"action":"lookup","output":"hits"}],"materials":["hits"],"steps":[{"id":"s1"}]}"""
        val decoded = Json.decodeFromString<RunIntervention>(raw)
        assertEquals(RunPhase.BEFORE_MAIN, decoded.phase)
        assertEquals(listOf("s1"), decoded.steps.map { it.id })
    }

    @Test fun `scope order and updated candidate are local to one run`() = runBlocking {
        fun text(s: String) = listOf(ChatMessagePart.Text(s))
        fun turn(i: Int) = listOf(ChatMessage("u$i", ChatRole.User, text("q$i")),
            ChatMessage("a$i", ChatRole.Assistant, text("a$i"), parentId = "u$i", finishedAt = i.toLong()))
        val lookup = InterventionStep("lookup", "lookup", context = StepContext.RECENT, recentTurns = 1)
        val check = InterventionStep("check", "check", context = StepContext.BRANCH)
        val polish = InterventionStep("polish", "polish", context = StepContext.REPLY, updateReply = true)
        val audit = polish.copy(id = "audit", updateReply = false)
        val stages = listOf(RunIntervention(RunPhase.BEFORE_MAIN, steps = listOf(lookup, check)),
            RunIntervention(RunPhase.BEFORE_COMMIT, steps = listOf(polish, audit)))
        val seen = mutableListOf<String>()
        val runtime = MainRunIntervention(stages, text("current"), turn(1) + turn(2), { _, step, history, input ->
            seen += step.id
            when (step.id) {
                "lookup" -> { assertEquals(listOf("u2", "a2"), history.map { it.id }); assertEquals(text("current"), input) }
                "check" -> { assertEquals(4, history.size); assertEquals(text("current") + text("lookup"), input) }
                "polish" -> { assertTrue(history.isEmpty()); assertEquals(text("candidate"), input) }
                "audit" -> { assertTrue(history.isEmpty()); assertEquals(text("polish"), input) }
            }
            text(step.id)
        })
        runtime.begin()
        assertEquals(text("lookup") + text("check"), runtime.materials)
        assertEquals(text("polish"), runtime.finish(text("candidate")))
        assertEquals(listOf("lookup", "check", "polish", "audit"), seen)
    }

    @Test fun `message window counts the current input and truncates by message not by turn`() = runBlocking {
        fun text(value: String) = listOf(ChatMessagePart.Text(value))
        val history = (1..40).map { ChatMessage("m$it", ChatRole.User, text("q$it")) }
        val sizes = listOf(1, 2, 30, 31, 200)
        val steps = sizes.map { InterventionStep(it.toString(), context = StepContext.MESSAGES, messageCount = it) }
        val observed = mutableListOf<List<String>>()
        val run = MainRunIntervention(listOf(RunIntervention(RunPhase.BEFORE_MAIN, steps = steps)), text("now"), history,
            { _, _, past, input -> observed += past.map { it.id }; assertEquals(text("now").first(), input.first()); text("done") }
        )
        run.begin()
        val last29 = (12..40).map { "m$it" }
        assertEquals(listOf(emptyList<String>(), listOf("m40"), last29, last29, last29), observed)
    }

    @Test fun `recovery reuses finished products and never replays an uncertain tool submission`(
        @org.junit.jupiter.api.io.TempDir dir: java.io.File,
    ) = runBlocking {
        val image = listOf(ChatMessagePart.Image("media://one"))
        InterventionStepStore(dir).once("s","run","finished") { image }
        assertEquals(image, InterventionStepStore(dir).once("s","run","finished") { error("duplicate submit") })
        runCatching { InterventionStepStore(dir).once("s","run","inflight") { error("interrupted") } }
        var repeated = false
        val error = runCatching { InterventionStepStore(dir).once("s","run","inflight") { repeated = true; image } }
        assertTrue(error.isFailure)
        assertFalse(repeated)
    }
}
