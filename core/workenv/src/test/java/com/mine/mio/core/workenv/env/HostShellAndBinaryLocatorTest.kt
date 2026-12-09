package com.mine.mio.core.workenv.env

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.workenv.process.ProcessLauncher
import com.mine.mio.core.workenv.process.ProcessStartOutcome
import com.mine.mio.core.workenv.process.ProcessState
import com.mine.mio.core.workenv.tool.WorkEnvApplyPatchTool
import com.mine.mio.core.workenv.tool.WorkEnvProcessTool
import com.mine.mio.core.workenv.tool.WorkEnvReadFileTool
import com.mine.mio.core.workenv.tool.WorkEnvShellTool
import com.mine.mio.core.workenv.tool.WorkEnvWriteFileTool
import com.mine.mio.core.workenv.tool.workenvTools
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class HostShellAndBinaryLocatorTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `SystemPathBinaryLocator 按平台扩展名定位并优先查 bundledBinDir`() {
        val bundled = File(tempDir, "bundled").apply { mkdirs() }
        val pathDir = File(tempDir, "pathdir").apply { mkdirs() }
        val winTool = File(pathDir, "mytool.exe").apply { writeText("stub") }
        val bundledTool = File(bundled, "mytool.exe").apply { writeText("bundled") }

        val winLocator = SystemPathBinaryLocator(
            bundledBinDir = bundled,
            pathEnvProvider = { pathDir.absolutePath },
            isWindows = true,
            pathExtProvider = { ".EXE;.CMD" },
        )
        assertEquals(bundledTool.canonicalFile, winLocator.locate("mytool")?.canonicalFile)

        val winPathOnly = SystemPathBinaryLocator(
            bundledBinDir = null,
            pathEnvProvider = { pathDir.absolutePath },
            isWindows = true,
            pathExtProvider = { ".EXE;.CMD" },
        )
        assertEquals(winTool.canonicalFile, winPathOnly.locate("mytool")?.canonicalFile)
        assertNull(winPathOnly.locate("definitely_not_existing_tool_xyz"))
    }

    @Test
    fun `Linux 与 Windows Shell argv 构造规则正确`() {
        assertEquals(
            listOf("/bin/bash", "-c", "echo hi"),
            LinuxHostShellBackend.buildArgv("/bin/bash", "echo hi"),
        )
        val psArgv = WindowsHostShellBackend.buildArgv("C:\\Windows\\powershell.exe", "Write-Output hi")
        assertEquals("-NoProfile", psArgv[1])
        assertEquals("-NonInteractive", psArgv[2])
        assertEquals("-Command", psArgv[3])
        assertTrue(psArgv[4].contains("UTF8"))
        assertTrue(psArgv[4].endsWith("Write-Output hi"))

        val cmdArgv = WindowsHostShellBackend.buildArgv("C:\\Windows\\System32\\cmd.exe", "echo hi")
        assertEquals(listOf("C:\\Windows\\System32\\cmd.exe", "/d", "/s", "/c", "chcp 65001 >nul && echo hi"), cmdArgv)
    }

    @Test
    fun `HostWorkEnvFactory 在当前宿主机真跑命令、中文 UTF-8、非零退出、超时与取消`() = runBlocking {
        val baseDir = File(tempDir, "mio_workenv")
        val projectDir = File(tempDir, "workspace_real").apply { mkdirs() }
        val engine = HostWorkEnvFactory.create(baseDir = baseDir, defaultDirectAccess = false)
        val env = engine.store.createHost("测试宿主机区", projectDir.absolutePath, directAccess = false)
        val roots = engine.roots(env.id)
        assertNotNull(roots)

        val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
        assertTrue(engine.shellBackend.isAvailable(env.id))

        // 1. 正常执行 + 中文 UTF-8 输出
        val echoCmd = if (isWindows) "Write-Output '你好Mio'" else "printf '你好Mio\\n'"
        val ok = engine.shellBackend.execute(
            ShellExecRequest(
                envId = env.id,
                command = echoCmd,
                cwd = roots!!.paths.defaultCwd,
                cwdFile = projectDir,
                timeoutMs = 15_000L,
                workspaceDir = projectDir,
                externalDir = null,
                skillsDir = null,
            ),
        )
        assertEquals(0, ok.exit)
        assertFalse(ok.timedOut)
        assertTrue(ok.output.contains("你好Mio"), "actual output: ${ok.output}")

        // 2. 非零退出码原样回传
        val failCmd = if (isWindows) "exit 7" else "exit 7"
        val failed = engine.shellBackend.execute(
            ShellExecRequest(
                envId = env.id,
                command = failCmd,
                cwd = roots.paths.defaultCwd,
                cwdFile = projectDir,
                timeoutMs = 15_000L,
                workspaceDir = projectDir,
                externalDir = null,
                skillsDir = null,
            ),
        )
        assertEquals(7, failed.exit)
        assertFalse(failed.timedOut)

        // 3. 超时强杀
        val sleepCmd = if (isWindows) "Start-Sleep -Seconds 10" else "sleep 10"
        val timedOut = engine.shellBackend.execute(
            ShellExecRequest(
                envId = env.id,
                command = sleepCmd,
                cwd = roots.paths.defaultCwd,
                cwdFile = projectDir,
                timeoutMs = 800L,
                workspaceDir = projectDir,
                externalDir = null,
                skillsDir = null,
            ),
        )
        assertTrue(timedOut.timedOut)
        assertEquals(-1, timedOut.exit)

        // 4. 协程取消不吞异常
        val job = async {
            engine.shellBackend.execute(
                ShellExecRequest(
                    envId = env.id,
                    command = sleepCmd,
                    cwd = roots.paths.defaultCwd,
                    cwdFile = projectDir,
                    timeoutMs = 15_000L,
                    workspaceDir = projectDir,
                    externalDir = null,
                    skillsDir = null,
                ),
            )
        }
        delay(250L)
        job.cancel()
        var cancelled = false
        try {
            job.await()
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)

        // 5. 后台进程经宿主机后端直写日志执行
        var settledState: ProcessState? = null
        val launchSpec = engine.shellRouter.prepareLaunch(
            ShellExecRequest(
                envId = env.id,
                command = echoCmd,
                cwd = roots.paths.defaultCwd,
                cwdFile = projectDir,
                timeoutMs = 15_000L,
                workspaceDir = projectDir,
                externalDir = null,
                skillsDir = null,
            ),
        )
        assertNotNull(launchSpec)
        val bgOut = engine.processes.launch(
            envId = env.id,
            sessionId = "s-host",
            workspaceBindingId = "",
            command = echoCmd,
            cwd = roots.paths.defaultCwd,
            mode = launchSpec!!.mode,
            runInBackground = true,
            isDaemon = false,
            waitMs = 1_000L,
            backgroundTimeoutMs = 15_000L,
            onBackgroundSettled = { settledState = it.state },
        ) { logFile -> ProcessLauncher.start(launchSpec, logFile) } as ProcessStartOutcome.Backgrounded
        val deadline = System.currentTimeMillis() + 15_000L
        while (settledState == null && System.currentTimeMillis() < deadline) {
            delay(50L)
        }
        assertEquals(ProcessState.FINISHED, settledState)
        val settled = engine.processes.find(bgOut.snapshot.id)
        assertNotNull(settled)
        assertTrue(settled!!.logFile.isFile)
        assertTrue(settled.logFile.readText().contains("你好Mio"))

        // 6. 能力探针与工具面自适应（#134 起宿主机工厂默认装配桌面 OS 沙箱槽位）
        val cap = engine.probe.get()
        assertTrue(cap.supportsContainer)
        assertTrue(cap.osName.isNotBlank())
        assertTrue(cap.shellName.isNotBlank())

        val tools = workenvTools(engine, fakeSelection(), fakeAssistants(), fakeSessions())
        assertEquals(11, tools.size)
        assertFalse(tools.any { it.definition.name == "workenv_native_shell" })
        assertFalse(tools.any { it.definition.name.startsWith("workenv_bg_") })
        assertTrue(tools.any { it.definition.name == WorkEnvApplyPatchTool.TOOL_NAME })
        assertTrue(tools.any { it.definition.name == WorkEnvProcessTool.TOOL_NAME })
        val shellTool = tools.first { it.definition.name == WorkEnvShellTool.TOOL_NAME }
        assertFalse(shellTool.definition.description.contains("apk add"))
        assertTrue(shellTool.definition.description.contains(cap.osName))
        assertTrue(shellTool.definition.description.contains("target"))

        // 7. 未绑定工作区时直接调用文件工具与默认原生 shell 可开箱运行；显式 target=container 返回未绑定提示
        val unboundSession = ChatSession(id = "s-unbound", assistantId = "a1", title = "未绑定", config = SessionConfig())
        val unboundTools = workenvTools(
            engine,
            fakeSelection(),
            fakeAssistants(Assistant(id = "a1", name = "A", avatar = "")),
            fakeSessions(unboundSession),
        )
        val writeTool = unboundTools.first { it.definition.name == WorkEnvWriteFileTool.TOOL_NAME }
        val readTool = unboundTools.first { it.definition.name == WorkEnvReadFileTool.TOOL_NAME }
        val unboundShell = unboundTools.first { it.definition.name == WorkEnvShellTool.TOOL_NAME }

        val wArgs = buildJsonObject { put("path", "hello.txt"); put("content", "直接原生运行") }
        val wRes = writeTool.invoke(wArgs, ToolCallContext(sessionId = "s-unbound", name = writeTool.definition.name, tool = writeTool, arguments = wArgs))
        assertFalse(wRes.isError, wRes.text)

        val rArgs = buildJsonObject { put("path", "hello.txt") }
        val rRes = readTool.invoke(rArgs, ToolCallContext(sessionId = "s-unbound", name = readTool.definition.name, tool = readTool, arguments = rArgs))
        assertFalse(rRes.isError, rRes.text)
        assertEquals("     1  直接原生运行\n（共 1 行）", rRes.text)

        val sArgs = buildJsonObject { put("command", echoCmd) }
        val sRes = unboundShell.invoke(sArgs, ToolCallContext(sessionId = "s-unbound", name = unboundShell.definition.name, tool = unboundShell, arguments = sArgs))
        assertFalse(sRes.isError, sRes.text)
        assertTrue(sRes.text.contains("你好Mio"), sRes.text)

        val cArgs = buildJsonObject { put("command", echoCmd); put("target", "container") }
        val cRes = unboundShell.invoke(cArgs, ToolCallContext(sessionId = "s-unbound", name = unboundShell.definition.name, tool = unboundShell, arguments = cArgs))
        assertTrue(cRes.isError)
        assertTrue(cRes.text.contains("未绑定工作区"), cRes.text)
    }

    private fun fakeSelection(): ChatSelection = ChatSelection(
        store = object : SelectionStore {
            override val modelId = MutableStateFlow("")
            override val assistantId = MutableStateFlow("")
            override val sessionId = MutableStateFlow("")
            override suspend fun setModelId(id: String) = Unit
            override suspend fun setAssistantId(id: String) = Unit
            override suspend fun setSessionId(id: String) = Unit
            override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) = Unit
            override fun startupSnapshot(): StartupSnapshot = StartupSnapshot()
            override fun syncStartupMirror(snapshot: StartupSnapshot) = Unit
        },
        sessionRepo = fakeSessions(),
    )

    private fun fakeAssistants(vararg list: Assistant): AssistantRepository = object : AssistantRepository {
        private val map = list.associateBy { it.id }
        override val assistants: Flow<List<Assistant>> = flowOf(list.toList())
        override fun assistantsSnapshot(): List<Assistant> = list.toList()
        override suspend fun assistantsNow(): List<Assistant> = list.toList()
        override suspend fun getById(id: String): Assistant? = map[id]
        override suspend fun upsert(assistant: Assistant) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun copy(id: String): Assistant? = null
    }

    private fun fakeSessions(vararg list: ChatSession): SessionRepository = object : SessionRepository {
        private val map = list.associateBy { it.id }
        override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> = flowOf(list.toList())
        override fun observeMainSessions(): Flow<List<ChatSession>> = flowOf(list.toList())
        override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> = flowOf(emptyList())
        override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> = list.map { it.id }
        override suspend fun mainSessionIds(): List<String> = list.map { it.id }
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
