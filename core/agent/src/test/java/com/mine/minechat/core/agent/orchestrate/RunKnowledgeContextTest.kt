package com.mine.minechat.core.agent.orchestrate

import com.mine.minechat.core.domain.automation.BeforeRunKnowledge
import com.mine.minechat.core.domain.tool.TurnIdentity
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class RunKnowledgeContextTest {
    @Test
    fun `reuse is confined to the source run and library`() = runBlocking {
        var calls = 0
        val action = BeforeRunKnowledge { _, _, _, _, _ -> "matches ${++calls}" }
        val run = RunKnowledgeContext(action, TurnIdentity("session"))
        assertEquals("matches 1", run.forAssembly("assistant", "model")("kb", "first"))
        assertEquals("matches 1", run.forAssembly("assistant", "model")("kb", "next"))
        assertEquals("", run.forAssembly("assistant", "model")("other", "next"))
        val next = RunKnowledgeContext(action, TurnIdentity("session"))
        assertEquals("matches 2", next.forAssembly("assistant", "model")("kb", "new run"))
    }

    @Test
    fun `missing initial macro never activates on a later step`() = runBlocking {
        val run = RunKnowledgeContext(BeforeRunKnowledge { _, _, _, _, _ -> error("late lookup") }, TurnIdentity("session"))
        run.forAssembly("assistant", "model")
        assertEquals("", run.forAssembly("assistant", "model")("kb", "later"))
    }
}
