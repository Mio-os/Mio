package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.AgentConfigDao
import com.mine.mio.core.database.dao.SessionDao
import com.mine.mio.core.database.entity.AgentConfigEntity
import com.mine.mio.core.database.entity.SessionEntity
import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.domain.repository.AutomationCreateResult
import com.mine.mio.core.model.AgentConfigOverrides
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.ExecutionKind
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Normal session creation/config writes followed by automation inheritance across the repositories. */
class AutomationWorkspaceInheritanceAuditTest {
    @Test
    fun `session scoped task inherits the active directory and binding generation`() = runBlocking {
        val fixture = configuredSession()
        val task = AutomationTask("audit-task", "Inspect project", anchorType = "SESSION", anchorId = "host",
            execution = ExecutionKind.CHILD)
        assertEquals(AutomationCreateResult.CREATED, fixture.repo.createWithBindings(task, AgentConfigOverrides()))

        val config = checkNotNull(fixture.repo.getById(task.id)?.resolvedConfig).values
        assertEquals("global-workspace", config.workenvId)
        assertEquals("/workspace/project-b", config.workspaceCwd,
            "The task follows the host session; resolving its config must not reset its working directory")
        assertEquals("binding-b", config.workspaceBindingId)
    }

    @Test
    fun `configured automation dispatch observes the active session directory`() = runBlocking {
        val fixture = configuredSession()
        val base = checkNotNull(fixture.repo.observeConfigBase("SESSION", "host").first()).values
        assertEquals("/workspace/project-b", base.workspaceCwd,
            "The dispatch baseline must include runtime fields stored in the session row")
        assertEquals("binding-b", base.workspaceBindingId)
    }

    private suspend fun configuredSession(): AutomationRepositoryFixture {
        val fixture = AutomationRepositoryFixture()
        val sessions = proxy<SessionDao> { method, args ->
            when (method) {
                "getById" -> fixture.sessions[args[0] as String]
                "upsert" -> {
                    val row = args[0] as SessionEntity
                    fixture.sessions[row.id] = row
                    Unit
                }
                else -> error(method)
            }
        }
        val configs = proxy<AgentConfigDao> { method, args ->
            when (method) {
                "get" -> fixture.configs[(args[0] as String) to (args[1] as String)]
                "upsert" -> {
                    val row = args[0] as AgentConfigEntity
                    fixture.configs[row.scope to row.ownerId] = row
                    Unit
                }
                else -> error(method)
            }
        }
        val repository = SessionRepositoryImpl(sessions, configs, object : AttachmentRepository {
            override suspend fun sweepOrphans(keepYoungerThanMs: Long): Int = error("unused")
        }, object : TransactionRunner {
            override suspend fun <R> run(block: suspend () -> R): R = block()
        })
        repository.createSession(ChatSession("host", "Project session", "a1")) { it }
        repository.updateConfig("host") { checkNotNull(it).copy(
            workspaceCwd = "/workspace/project-b", workspaceBindingId = "binding-b", workspaceContext = true,
        ) }
        assertEquals("/workspace/project-b", repository.getById("host")?.config?.workspaceCwd)
        return fixture
    }

    private inline fun <reified T> proxy(noinline call: (String, Array<Any?>) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
            call(method.name, args ?: emptyArray())
        } as T
}
