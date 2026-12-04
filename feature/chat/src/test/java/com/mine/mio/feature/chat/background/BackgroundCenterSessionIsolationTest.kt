package com.mine.mio.feature.chat.background

import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.ActiveBackgroundRun
import com.mine.mio.core.domain.session.AgentDisplayEvent
import com.mine.mio.core.domain.session.AgentLiveView
import com.mine.mio.core.domain.session.AgentPresentation
import com.mine.mio.core.domain.tool.BackgroundJobCenter
import com.mine.mio.core.domain.tool.BackgroundJobSnapshot
import com.mine.mio.core.domain.tool.JobKind
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.Goal
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SessionType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 后台中心严格按会话隔离回归测试：
// 1) 会话 A 的运行中/已结束后台作业绝不串入懒创建新会话（null）、新落库会话 B 或子代理会话 A1；
// 2) 子代理页按自身 sessionId 展示下级代理与自身后台作业，不受主会话全局选中态污染；
// 3) 归属当前会话的自动化子代理（parentSessionId == 当前会话）正常保留在 children 中，其他会话不串台。
class BackgroundCenterSessionIsolationTest {

    @Test
    fun filterSessionJobsStrictlyIsolatesAcrossSessionsAndLazyNewChat() {
        val jobs = listOf(
            job(id = "sleep-a", sessionId = "sid-A", state = "running"),
            job(id = "done-a", sessionId = "sid-A", state = "finished"),
            job(id = "mcp-b", sessionId = "sid-B", state = "running"),
            job(id = "sub-a1", sessionId = "sub-A1", state = "running"),
            job(id = "orphan-null", sessionId = null, state = "running"),
            job(id = "orphan-blank", sessionId = "", state = "running"),
        )

        assertEquals(listOf("sleep-a", "done-a"), filterSessionJobs("sid-A", jobs).map { it.id })
        assertEquals(listOf("mcp-b"), filterSessionJobs("sid-B", jobs).map { it.id })
        assertEquals(listOf("sub-a1"), filterSessionJobs("sub-A1", jobs).map { it.id })
        assertTrue(filterSessionJobs(null, jobs).isEmpty())
        assertTrue(filterSessionJobs("", jobs).isEmpty())
        assertTrue(filterSessionJobs("   ", jobs).isEmpty())
        assertTrue(filterSessionJobs("sid-C", jobs).isEmpty())
    }

    @Test
    fun sessionBackgroundScopeIsolatesJobsAndSubagentsByExplicitPageSessionId() = runBlocking {
        val jobFlow = MutableStateFlow(
            listOf(
                job(id = "sleep-a", sessionId = "sid-A", state = "running"),
                job(id = "sub-job", sessionId = "sub-A1", state = "running"),
            ),
        )
        val childA1 = ChatSession(
            id = "sub-A1",
            title = "子代理 A1",
            assistantId = "asst-1",
            parentSessionId = "sid-A",
            sessionType = SessionType.SUBAGENT,
            depth = 1,
        )
        val autoChildA = ChatSession(
            id = "auto-A",
            title = "记忆沉淀",
            assistantId = "asst-1",
            parentSessionId = "sid-A",
            sessionType = SessionType.SUBAGENT,
            depth = 1,
            dispatchedByAutomation = true,
        )
        val grandChild = ChatSession(
            id = "sub-A1-1",
            title = "孙代理",
            assistantId = "asst-1",
            parentSessionId = "sub-A1",
            sessionType = SessionType.SUBAGENT,
            depth = 2,
        )
        val sessionsRepo = FakeSessionRepo(listOf(childA1, autoChildA, grandChild))
        val presentation = FakePresentation(
            runningIds = setOf("sub-A1", "auto-A"),
            automationRuns = listOf(
                ActiveBackgroundRun("run-other", "sid-OTHER", "别的会话自动化", 1L),
            ),
        )
        val scope = SessionBackgroundScope(
            sessions = sessionsRepo,
            jobCenter = FakeJobCenter(jobFlow),
            presentation = presentation,
        )

        // 主会话 A：只见 A 自己的 sleep 作业与直属子代理（含本会话派生的记忆沉淀子代理）
        assertEquals(listOf("sleep-a"), scope.currentJobsFor("sid-A").map { it.id })
        assertEquals(listOf("sleep-a"), scope.jobsFor("sid-A").first().map { it.id })
        assertEquals(listOf("sub-A1", "auto-A"), scope.childrenFor("sid-A").first().map { it.id })
        assertEquals(setOf("sub-A1", "auto-A"), scope.runningSubagentIdsFor("sid-A").first())

        // 懒创建新会话（null）：立即归零，不遗留 A 的任何作业或子代理
        assertTrue(scope.currentJobsFor(null).isEmpty())
        assertTrue(scope.jobsFor(null).first().isEmpty())
        assertTrue(scope.childrenFor(null).first().isEmpty())
        assertTrue(scope.runningSubagentIdsFor(null).first().isEmpty())

        // 落库的新会话 B：严格隔离，不显示 A 剩余的 sleep 作业，也不混入别的会话自动化
        assertTrue(scope.currentJobsFor("sid-B").isEmpty())
        assertTrue(scope.jobsFor("sid-B").first().isEmpty())
        assertTrue(scope.childrenFor("sid-B").first().isEmpty())
        assertTrue(scope.runningSubagentIdsFor("sid-B").first().isEmpty())

        // 子代理页 sub-A1：按自身 sessionId 隔离，只见归属 sub-A1 自己的作业与下级代理
        assertEquals(listOf("sub-job"), scope.currentJobsFor("sub-A1").map { it.id })
        assertEquals(listOf("sub-job"), scope.jobsFor("sub-A1").first().map { it.id })
        assertEquals(listOf("sub-A1-1"), scope.childrenFor("sub-A1").first().map { it.id })
        assertTrue(scope.runningSubagentIdsFor("sub-A1").first().isEmpty())
    }

    private fun job(id: String, sessionId: String?, state: String) = BackgroundJobSnapshot(
        id = id,
        command = "sleep 30",
        state = state,
        startedAt = 1_000L,
        kind = JobKind.SHELL,
        title = "sleep 30",
        sessionId = sessionId,
    )

    private class FakeJobCenter(
        override val jobs: StateFlow<List<BackgroundJobSnapshot>>,
    ) : BackgroundJobCenter {
        override suspend fun readOutput(id: String): String = ""
        override fun cancel(id: String) = Unit
    }

    private class FakePresentation(
        private val runningIds: Set<String>,
        automationRuns: List<ActiveBackgroundRun>,
    ) : AgentPresentation {
        override val events: Flow<AgentDisplayEvent> = emptyFlow()
        override val activeAutomationRuns: StateFlow<List<ActiveBackgroundRun>> = MutableStateFlow(automationRuns)
        override fun running(sessionId: String): Flow<Boolean> = flowOf(sessionId in runningIds)
        override fun live(sessionId: String): Flow<AgentLiveView?> = flowOf(null)
        override fun observeGoal(sessionId: String): StateFlow<Goal?> = MutableStateFlow(null)
    }

    private class FakeSessionRepo(private val items: List<ChatSession>) : SessionRepository {
        private val flow = MutableStateFlow(items)
        override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> = flow
        override fun observeMainSessions(): Flow<List<ChatSession>> = flow
        override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> =
            flow.map { list -> list.filter { it.parentSessionId == parentSessionId } }
        override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> = items.map { it.id }
        override suspend fun mainSessionIds(): List<String> = items.filter { it.sessionType == SessionType.MAIN }.map { it.id }
        override suspend fun getById(id: String): ChatSession? = items.firstOrNull { it.id == id }
        override fun observeById(id: String): Flow<ChatSession?> = flowOf(items.firstOrNull { it.id == id })
        override suspend fun latestWithMessages(assistantId: String): ChatSession? = null
        override suspend fun upsert(session: ChatSession) = Unit
        override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun delete(ids: List<String>) = Unit
        override suspend fun setPinned(id: String, pinned: Boolean) = Unit
        override suspend fun setPinned(ids: List<String>, pinned: Boolean) = Unit
        override suspend fun rename(id: String, title: String) = Unit
        override suspend fun touch(id: String) = Unit
        override suspend fun sweepOrphanChildren() = Unit
        override suspend fun sweepDerivedSessions(cutoff: Long): Int = 0
        override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) = Unit
    }
}
