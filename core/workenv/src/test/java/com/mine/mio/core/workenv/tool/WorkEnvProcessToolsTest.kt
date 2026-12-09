package com.mine.mio.core.workenv.tool

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.tool.AgentEvent
import com.mine.mio.core.domain.tool.BackgroundResultSink
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.workenv.env.HostWorkEnvFactory
import com.mine.mio.core.workenv.process.ManagedProcessSnapshot
import com.mine.mio.core.workenv.process.ProcessState
import com.mine.mio.core.workenv.process.SleepCommandGuard
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// SleepCommandGuard + WorkEnvShellTool + WorkEnvProcessTool + WorkEnvJobProvider 端到端契约单测。
class WorkEnvProcessToolsTest {

    private val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

    @Test
    fun `sleep guard blocks foreground long sleep and allows valid patterns`() {
        assertNotNull(SleepCommandGuard.blockReason("sleep 30", runInBackground = false))
        assertNotNull(SleepCommandGuard.blockReason("sleep 25", runInBackground = false))
        assertNotNull(SleepCommandGuard.blockReason("sleep 30 > /dev/null", runInBackground = false))
        assertNotNull(SleepCommandGuard.blockReason("sleep 60 && echo done", runInBackground = false))

        assertNull(SleepCommandGuard.blockReason("sleep 30", runInBackground = true))
        assertNull(SleepCommandGuard.blockReason("sleep 5", runInBackground = false))
        assertNull(SleepCommandGuard.blockReason("sleep 24.9", runInBackground = false))
        assertNull(SleepCommandGuard.blockReason("FOO=1 sleep 30", runInBackground = false))
        assertNull(SleepCommandGuard.blockReason("echo a; sleep 30", runInBackground = false))
        assertNull(SleepCommandGuard.blockReason("/bin/sleep 30", runInBackground = false))
    }

    @Test
    fun `settlementEvent maps FINISHED and FAILED only`(@TempDir temp: File) {
        fun snap(state: ProcessState) = ManagedProcessSnapshot(
            id = "proc-12345678",
            envId = "env-1",
            sessionId = "s1",
            workspaceBindingId = "b1",
            command = "echo ok",
            cwd = "/workspace",
            mode = "linux_host",
            isDaemon = false,
            startedAt = 1_000L,
            finishedAt = 2_000L,
            state = state,
            exit = if (state == ProcessState.FINISHED) 0 else -1,
            error = if (state == ProcessState.FAILED) "超时" else null,
            logFile = File(temp, "proc-12345678.log"),
        )

        val fin = WorkEnvShellTool.settlementEvent(snap(ProcessState.FINISHED), "s1")
        assertEquals(AgentEvent.Kind.FINISHED, fin?.kind)
        assertTrue(fin!!.text.contains("workenv_process"))

        val fail = WorkEnvShellTool.settlementEvent(snap(ProcessState.FAILED), "s1")
        assertEquals(AgentEvent.Kind.FAILED, fail?.kind)
        assertTrue(fail!!.text.contains("workenv_process"))

        assertNull(WorkEnvShellTool.settlementEvent(snap(ProcessState.CANCELLED), "s1"))
        assertNull(WorkEnvShellTool.settlementEvent(snap(ProcessState.RUNNING), "s1"))
    }

    @Test
    fun `shell and process tools support live read, session isolation, job provider, and stop`(@TempDir temp: File) = runBlocking {
        val engine = HostWorkEnvFactory.create(baseDir = File(temp, "workenv"), defaultDirectAccess = false)
        val events = mutableListOf<AgentEvent>()
        val sink = BackgroundResultSink { events += it }
        val s1 = ChatSession(id = "s1", assistantId = "a1", title = "会话1", config = SessionConfig())
        val s2 = ChatSession(id = "s2", assistantId = "a1", title = "会话2", config = SessionConfig())
        val tools = workenvTools(engine, selectionFor("s1"), fakeAssistants(), fakeSessions(s1, s2), sink)
        val shell = tools.first { it.definition.name == WorkEnvShellTool.TOOL_NAME }
        val proc = tools.first { it.definition.name == WorkEnvProcessTool.TOOL_NAME }
        val provider = WorkEnvJobProvider(engine)

        suspend fun callTool(
            tool: com.mine.mio.core.domain.tool.Tool,
            args: kotlinx.serialization.json.JsonObject,
            sessionId: String,
        ) = tool.invoke(args, ToolCallContext(sessionId = sessionId, name = tool.definition.name, tool = tool, arguments = args))

        try {
            // 1. 拦截前台长 sleep
            val blocked = callTool(shell, buildJsonObject { put("command", "sleep 30") }, "s1")
            assertTrue(blocked.isError)
            assertTrue(blocked.text.contains("sleep 30"))

            // 2. 启动后台常驻命令，验证运行中可读实时输出 + WorkEnvJobProvider 同源可读 + 跨会话隔离 + stop
            val cmd = if (isWindows) {
                "echo LIVE_LINE_1; Start-Sleep -Seconds 15"
            } else {
                "echo LIVE_LINE_1; sleep 15"
            }
            val started = callTool(
                shell,
                buildJsonObject {
                    put("command", cmd)
                    put("is_daemon", true)
                },
                "s1",
            )
            assertFalse(started.isError, started.text)
            val idMatch = Regex("""process_id=(proc-[0-9a-f]+)""").find(started.text)
            assertNotNull(idMatch, "未返回 process_id: ${started.text}")
            val procId = idMatch!!.groupValues[1]

            // list 仅对本会话可见
            val listS1 = callTool(proc, buildJsonObject { put("action", "list") }, "s1")
            assertTrue(listS1.text.contains(procId))
            val listS2 = callTool(proc, buildJsonObject { put("action", "list") }, "s2")
            assertFalse(listS2.text.contains(procId))

            // 跨会话读应被拒
            val crossRead = callTool(
                proc,
                buildJsonObject {
                    put("action", "read")
                    put("process_id", procId)
                },
                "s2",
            )
            assertTrue(crossRead.isError)

            // 运行中实时读取输出（workenv_process 与 WorkEnvJobProvider 双验证）
            val deadline = System.currentTimeMillis() + 8_000L
            var sawLive = false
            while (System.currentTimeMillis() < deadline) {
                val read = callTool(
                    proc,
                    buildJsonObject {
                        put("action", "read")
                        put("process_id", procId)
                        put("tail_chars", 500)
                    },
                    "s1",
                )
                if (read.text.contains("LIVE_LINE_1")) {
                    sawLive = true
                    assertTrue(read.text.contains("running"))
                    break
                }
                delay(50L)
            }
            assertTrue(sawLive, "运行中应通过 workenv_process 实时读到 LIVE_LINE_1")
            assertTrue(provider.readOutput(procId).contains("LIVE_LINE_1"), "后台中心提供者运行中应实时可读")

            // stop 终止进程
            val stopped = callTool(
                proc,
                buildJsonObject {
                    put("action", "stop")
                    put("process_id", procId)
                },
                "s1",
            )
            assertFalse(stopped.isError, stopped.text)
            assertTrue(stopped.text.contains("已终止"))
        } finally {
            engine.processes.shutdown()
        }
    }

    @Test
    fun `ProcessSessionManager emits one-shot progress reminder while still running`(@TempDir temp: File) = runBlocking {
        val jobsDir = File(temp, "jobs").apply { mkdirs() }
        var clock = 1_000L
        val manager = com.mine.mio.core.workenv.process.ProcessSessionManager(
            jobsDir = jobsDir,
            now = { clock },
        )
        val reminders = mutableListOf<Pair<String, String>>()
        val release = java.util.concurrent.CountDownLatch(1)
        try {
            val outcome = manager.launch(
                envId = "env-1",
                sessionId = "s1",
                workspaceBindingId = "b1",
                command = "long-build",
                cwd = "/workspace",
                mode = "test",
                runInBackground = true,
                isDaemon = false,
                waitMs = 1_000L,
                backgroundTimeoutMs = 60_000L,
                notifyAfterMs = 500L,
                onProgressReminder = { snap, tail -> reminders += snap.id to tail },
            ) { logFile ->
                logFile.writeText("building step 1...\nContinue? [y/n]")
                object : com.mine.mio.core.workenv.process.ManagedProcessHandle {
                    override val isAlive: Boolean get() = release.count > 0
                    override val exitCode: Int? get() = if (release.count == 0L) 0 else null
                    override fun awaitExit(timeoutMs: Long): Boolean =
                        release.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
                    override fun writeInput(bytes: ByteArray) = Unit
                    override fun sendInterrupt() = release.countDown()
                    override fun sendEof() = Unit
                    override fun destroyTree() = release.countDown()
                }
            }
            assertTrue(outcome is com.mine.mio.core.workenv.process.ProcessStartOutcome.Backgrounded)
            // 时钟推进到 notifyAfterMs 之后
            clock = 1_600L
            val deadline = System.currentTimeMillis() + 3_000L
            while (reminders.isEmpty() && System.currentTimeMillis() < deadline) delay(30)
            assertEquals(1, reminders.size, "应触发一次仍在运行提醒")
            assertTrue(reminders.single().second.contains("Continue? [y/n]"))

            // 继续推进时间，确认只提醒一次（不刷屏）
            clock = 5_000L
            delay(250)
            assertEquals(1, reminders.size, "进度提醒应为一次性，不重复刷屏")
            release.countDown()
        } finally {
            release.countDown()
            manager.shutdown()
        }
    }

    private fun selectionFor(sessionId: String) = ChatSelection(
        store = object : SelectionStore {
            override val modelId = MutableStateFlow("")
            override val assistantId = MutableStateFlow("a1")
            override val sessionId = MutableStateFlow(sessionId)
            override suspend fun setModelId(id: String) = Unit
            override suspend fun setAssistantId(id: String) = Unit
            override suspend fun setSessionId(id: String) = Unit
            override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) = Unit
            override fun startupSnapshot(): StartupSnapshot = StartupSnapshot()
            override fun syncStartupMirror(snapshot: StartupSnapshot) = Unit
        },
        sessionRepo = fakeSessions(),
    )

    private fun fakeAssistants(): AssistantRepository = object : AssistantRepository {
        private val a = Assistant(id = "a1", name = "测试助手", avatar = "")
        override val assistants: Flow<List<Assistant>> = flowOf(listOf(a))
        override fun assistantsSnapshot(): List<Assistant> = listOf(a)
        override suspend fun assistantsNow(): List<Assistant> = listOf(a)
        override suspend fun getById(id: String): Assistant? = if (id == "a1") a else null
        override suspend fun upsert(assistant: Assistant) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun copy(id: String): Assistant? = null
    }

    private fun fakeSessions(vararg items: ChatSession): SessionRepository = object : SessionRepository {
        private val map = items.associateBy { it.id }
        override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> = flowOf(items.toList())
        override fun observeMainSessions(): Flow<List<ChatSession>> = flowOf(items.toList())
        override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> = flowOf(emptyList())
        override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> = items.map { it.id }
        override suspend fun mainSessionIds(): List<String> = items.map { it.id }
        override suspend fun getById(id: String): ChatSession? = map[id]
        override fun observeById(id: String): Flow<ChatSession?> = flowOf(map[id])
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
