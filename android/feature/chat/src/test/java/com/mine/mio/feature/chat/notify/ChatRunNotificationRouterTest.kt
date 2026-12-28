package com.mine.mio.feature.chat.notify

import com.mine.mio.core.domain.session.AgentDisplayEvent
import com.mine.mio.core.domain.session.AgentLiveView
import com.mine.mio.core.domain.session.AgentPresentation
import com.mine.mio.core.domain.session.AgentQueries
import com.mine.mio.core.domain.session.AgentRunView
import com.mine.mio.core.domain.session.AgentTerminalEvent
import com.mine.mio.core.domain.session.AgentTerminalKind
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.Goal
import com.mine.mio.core.model.RunSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChatRunNotificationRouterTest {

    private class FakePresentation : AgentPresentation {
        override val events: Flow<AgentDisplayEvent> = emptyFlow()
        val terminals = MutableSharedFlow<AgentTerminalEvent>(extraBufferCapacity = 16)
        override val terminalEvents: Flow<AgentTerminalEvent> = terminals
        override fun running(sessionId: String): Flow<Boolean> = flowOf(false)
        override fun live(sessionId: String): Flow<AgentLiveView?> = flowOf(null)
        override fun observeGoal(sessionId: String): StateFlow<Goal?> = MutableStateFlow(null)
    }

    private class FakeQueries(var runList: List<AgentRunView> = emptyList()) : AgentQueries {
        override suspend fun run(runId: String): AgentRunView? = runList.firstOrNull { it.runId == runId }
        override suspend fun awaitRun(runId: String): AgentRunView? = run(runId)
        override suspend fun runs(): List<AgentRunView> = runList
        override suspend fun timeline(sessionId: String): List<ChatMessage> = emptyList()
    }

    @Test
    fun `foreground same session routes to snackbar without system notification`() = runBlocking {
        val foreground = MutableStateFlow(true)
        val snackbars = mutableListOf<String>()
        val notifications = mutableListOf<Triple<String, String, String>>()
        val router = ChatRunNotificationRouter(
            presentation = FakePresentation(),
            queries = FakeQueries(),
            isForeground = foreground,
            postSystemFailure = { sid, rid, msg -> notifications += Triple(sid, rid, msg); true },
            mainDispatcher = Dispatchers.Unconfined,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )
        router.attachHost(object : VisibleSessionPromptHost {
            override val sessionId = "s1"
            override fun showError(message: String): Boolean {
                snackbars += message
                return true
            }
        })

        router.handleTerminal(AgentTerminalEvent("s1", "r1", AgentTerminalKind.FAILED, message = "HTTP 502"))

        assertEquals(listOf("HTTP 502"), snackbars)
        assertTrue(notifications.isEmpty())
    }

    @Test
    fun `other session or home or background routes to system notification and deduplicates by runId`() = runBlocking {
        val foreground = MutableStateFlow(true)
        val snackbars = mutableListOf<String>()
        val notifications = mutableListOf<Triple<String, String, String>>()
        val router = ChatRunNotificationRouter(
            presentation = FakePresentation(),
            queries = FakeQueries(),
            isForeground = foreground,
            postSystemFailure = { sid, rid, msg -> notifications += Triple(sid, rid, msg); true },
            mainDispatcher = Dispatchers.Unconfined,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )
        router.attachHost(object : VisibleSessionPromptHost {
            override val sessionId = "s1"
            override fun showError(message: String): Boolean {
                snackbars += message
                return true
            }
        })

        // Other session while foreground -> system notification
        router.handleTerminal(AgentTerminalEvent("s2", "r2", AgentTerminalKind.FAILED, message = "timeout"))
        // Duplicate same runId -> ignored
        router.handleTerminal(AgentTerminalEvent("s2", "r2", AgentTerminalKind.FAILED, message = "timeout"))
        // App backgrounded even for s1 -> system notification
        foreground.value = false
        router.handleTerminal(AgentTerminalEvent("s1", "r3", AgentTerminalKind.FAILED, message = "rate limit"))
        // Cancelled / interrupted / completed -> zero failure notifications
        router.handleTerminal(AgentTerminalEvent("s1", "r4", AgentTerminalKind.CANCELLED))
        router.handleTerminal(AgentTerminalEvent("s1", "r5", AgentTerminalKind.INTERRUPTED))
        router.handleTerminal(AgentTerminalEvent("s1", "r6", AgentTerminalKind.COMPLETED))

        assertTrue(snackbars.isEmpty())
        assertEquals(
            listOf(Triple("s2", "r2", "timeout"), Triple("s1", "r3", "rate limit")),
            notifications,
        )
    }

    @Test
    fun `backfill notifies in-process failure once and skips cold-start historical failures`() = runBlocking {
        val foreground = MutableStateFlow(false)
        val notifications = mutableListOf<Triple<String, String, String>>()
        val queries = FakeQueries(
            listOf(
                // Previous process historical failure -> must NOT auto-notify on cold start
                AgentRunView("r-old", "s1", RunSource.USER, AgentRunView.State.FAILED, null, "old_err", startedAt = 900L),
                // Previous process interrupted -> must NOT auto-notify
                AgentRunView("r-int", "s1", RunSource.USER, AgentRunView.State.INTERRUPTED, null, null, startedAt = 950L),
                // Current process early failure -> MUST notify once during startup race backfill
                AgentRunView("r-new", "s2", RunSource.USER, AgentRunView.State.FAILED, null, "net_err", startedAt = 1050L),
            ),
        )
        val router = ChatRunNotificationRouter(
            presentation = FakePresentation(),
            queries = queries,
            isForeground = foreground,
            postSystemFailure = { sid, rid, msg -> notifications += Triple(sid, rid, msg); true },
            processStartedAtMs = 1000L,
            mainDispatcher = Dispatchers.Unconfined,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )

        router.backfillInProcessTerminals()
        // Repeated backfill or late duplicate event must not re-fire
        router.backfillInProcessTerminals()
        router.handleTerminal(AgentTerminalEvent("s2", "r-new", AgentTerminalKind.FAILED, message = "net_err"))

        assertEquals(listOf(Triple("s2", "r-new", "net_err")), notifications)
    }

    @Test
    fun `detached host returning false falls back to system notification`() = runBlocking {
        val foreground = MutableStateFlow(true)
        val notifications = mutableListOf<Triple<String, String, String>>()
        val router = ChatRunNotificationRouter(
            presentation = FakePresentation(),
            queries = FakeQueries(),
            isForeground = foreground,
            postSystemFailure = { sid, rid, msg -> notifications += Triple(sid, rid, msg); true },
            mainDispatcher = Dispatchers.Unconfined,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )
        router.attachHost(object : VisibleSessionPromptHost {
            override val sessionId = "s1"
            override fun showError(message: String): Boolean = false
        })

        router.handleTerminal(AgentTerminalEvent("s1", "r9", AgentTerminalKind.FAILED, message = "broken"))
        assertEquals(listOf(Triple("s1", "r9", "broken")), notifications)
    }

    @Test
    fun `R06_ensureStarted attaches collector before snapshot and does not lose early failure`() = runBlocking {
        val queue = ArrayList<Runnable>()
        val dispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) { queue += block }
        }
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val presentation = FakePresentation()
        val queries = FakeQueries(
            listOf(AgentRunView("r1", "s1", RunSource.USER, AgentRunView.State.RUNNING, null, "TURN_FAILED", startedAt = 1100L)),
        )
        val notifications = mutableListOf<String>()
        val router = ChatRunNotificationRouter(
            presentation = presentation,
            queries = queries,
            isForeground = MutableStateFlow(false),
            postSystemFailure = { _, rid, _ -> notifications += rid; true },
            processStartedAtMs = 1000L,
            mainDispatcher = Dispatchers.Unconfined,
            scope = scope,
        )
        try {
            router.ensureStarted()
            queue.removeAt(queue.lastIndex).run()
            queries.runList = listOf(AgentRunView("r1", "s1", RunSource.USER, AgentRunView.State.FAILED, null, "TURN_FAILED", startedAt = 1100L))
            assertTrue(presentation.terminals.tryEmit(AgentTerminalEvent("s1", "r1", AgentTerminalKind.FAILED, message = "reset")))
            while (queue.isNotEmpty()) queue.removeAt(0).run()
            router.backfillInProcessTerminals()
            assertEquals(listOf("r1"), notifications)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `R07_dedup eviction does not re-enable backfill for already dispatched runs`() = runBlocking {
        val notifications = mutableListOf<String>()
        val queries = FakeQueries(
            listOf(
                AgentRunView("r1", "s1", RunSource.USER, AgentRunView.State.FAILED, null, "e1", startedAt = 1100L),
                AgentRunView("r2", "s1", RunSource.USER, AgentRunView.State.FAILED, null, "e2", startedAt = 1200L),
            ),
        )
        val router = ChatRunNotificationRouter(
            presentation = FakePresentation(),
            queries = queries,
            isForeground = MutableStateFlow(false),
            postSystemFailure = { _, rid, _ -> notifications += rid; true },
            processStartedAtMs = 1000L,
            mainDispatcher = Dispatchers.Unconfined,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            maxDedupEntries = 1,
        )
        router.handleTerminal(AgentTerminalEvent("s1", "r1", AgentTerminalKind.FAILED, message = "first"))
        router.handleTerminal(AgentTerminalEvent("s1", "r2", AgentTerminalKind.FAILED, message = "second"))
        router.backfillInProcessTerminals()
        assertEquals(listOf("r1", "r2"), notifications)
    }

    @Test
    fun `S05_late duplicate terminal event does not notify again after dedup eviction`() = runBlocking {
        val notifications = mutableListOf<String>()
        val router = ChatRunNotificationRouter(
            presentation = FakePresentation(),
            queries = FakeQueries(),
            isForeground = MutableStateFlow(false),
            postSystemFailure = { _, rid, _ -> notifications += rid; true },
            mainDispatcher = Dispatchers.Unconfined,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            maxDedupEntries = 1,
        )
        router.handleTerminal(AgentTerminalEvent("s1", "r1", AgentTerminalKind.FAILED, message = "reset"))
        router.handleTerminal(AgentTerminalEvent("s2", "r2", AgentTerminalKind.FAILED, message = "timeout"))
        router.handleTerminal(AgentTerminalEvent("s1", "r1", AgentTerminalKind.FAILED, message = "TURN_FAILED"))
        assertEquals(listOf("r1", "r2"), notifications)
    }

    @Test
    fun `F1_queued run seen during backfill retains eligibility when it later fails`() = runBlocking {
        val notifications = mutableListOf<String>()
        val queries = FakeQueries(
            listOf(AgentRunView("r1", "s1", RunSource.USER, AgentRunView.State.QUEUED, null, null, startedAt = 1100L)),
        )
        val router = ChatRunNotificationRouter(
            presentation = FakePresentation(),
            queries = queries,
            isForeground = MutableStateFlow(false),
            postSystemFailure = { _, rid, _ -> notifications += rid; true },
            processStartedAtMs = 1000L,
            mainDispatcher = Dispatchers.Unconfined,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )
        router.backfillInProcessTerminals()
        val fail = AgentTerminalEvent("s1", "r1", AgentTerminalKind.FAILED, message = "failed after queue")
        router.handleTerminal(fail)
        router.handleTerminal(fail)
        assertEquals(listOf("r1"), notifications)
    }
}
