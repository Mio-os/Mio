package com.mine.minechat.core.domain.tool

import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScopedQuestionBusTest {
    private fun question(id: String, session: String, owner: String) =
        PendingQuestion(id, "choose", emptyList(), false, 0, sessionId = session, rootSessionId = owner)

    @Test
    fun `answers are owned by the real root and a child question remains routed to its parent`() = runTest {
        val bus = QuestionBusImpl()
        val a = async { bus.ask(question("a", "child-a", "root-a")) }
        val b = async { bus.ask(question("b", "root-b", "root-b")) }
        runCurrent()
        bus.answer("root-b", "a", "wrong")
        assertFalse(a.isCompleted)
        bus.answer("root-a", "a", "right")
        assertEquals("right", a.await())
        assertEquals(listOf("b"), bus.pending.value.map { it.id })
        b.cancelAndJoin()
        assertTrue(bus.pending.value.isEmpty())
    }

    @Test
    fun `deleting one child and detaching one owner leave other questions untouched`() = runTest {
        val bus = QuestionBusImpl()
        val a = async { runCatching { bus.ask(question("a", "child-a", "root-a")) } }
        val sibling = async { runCatching { bus.ask(question("sibling", "child-b", "root-a")) } }
        val other = async { bus.ask(question("other", "root-b", "root-b")) }
        runCurrent()
        bus.cancelSession("child-a")
        assertTrue(a.await().exceptionOrNull() is InteractionUnavailableException)
        assertEquals(listOf("sibling", "other"), bus.pending.value.map { it.id })
        bus.cancelOwner("root-a")
        assertTrue(sibling.await().exceptionOrNull() is InteractionUnavailableException)
        assertEquals(listOf("other"), bus.pending.value.map { it.id })
        other.cancelAndJoin()
    }

    @Test
    fun `missing host ends before adding a waiter`() = runTest {
        val bus = QuestionBusImpl { false }
        assertTrue(runCatching { bus.ask(question("a", "child", "root")) }.exceptionOrNull() is InteractionUnavailableException)
        assertTrue(bus.pending.value.isEmpty())
    }
}
