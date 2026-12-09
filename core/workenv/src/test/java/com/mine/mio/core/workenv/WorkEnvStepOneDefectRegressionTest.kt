package com.mine.mio.core.workenv

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.DEFAULT_WORKSPACE_CWD
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.model.WorkEnvKind
import com.mine.mio.core.workenv.env.AndroidNativeShellBackend
import com.mine.mio.core.workenv.env.HostWorkEnvFactory
import com.mine.mio.core.workenv.env.LinuxHostShellBackend
import com.mine.mio.core.workenv.env.ShellExecRequest
import com.mine.mio.core.workenv.env.WindowsHostShellBackend
import com.mine.mio.core.workenv.filecore.PathGuard
import com.mine.mio.core.workenv.linuxenv.WorkEnvShellException
import com.mine.mio.core.workenv.tool.WorkEnvListFilesTool
import com.mine.mio.core.workenv.tool.WorkEnvToolContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.lang.reflect.Proxy

// 阶段 1（M10）四项复审缺陷永久回归：
// 1. 宿主机工作区绑定默认 workspaceCwd="/workspace" 携带 workspaceConfig 调用工具不被误拦；
// 2. Android 原生 / Linux / Windows Shell 指定不存在的 cwd 明确报错，不静默回退工作区根；
// 3. PathGuard 对已带尾分隔符的根路径（C:\ 与 /）允许子路径且仍防兄弟前缀越界；
// 4. 未绑定会话经 WorkEnvWorkspaceSource 可获取默认原生环境 cwd 与实时 environment 摘要。
class WorkEnvStepOneDefectRegressionTest {

    @Test
    fun hostWorkspacePinnedDefaultWorkspaceCwdIsNotFalseRejected(@TempDir temp: File) = runBlocking {
        val dataDir = File(temp, "data").apply { mkdirs() }
        val projectDir = File(temp, "project").apply { mkdirs() }
        File(projectDir, "hello.txt").writeText("hi")

        val engine = HostWorkEnvFactory.create(dataDir)
        val env = engine.store.create("proj", WorkEnvKind.HOST_SANDBOX, projectDir.absolutePath)
        val config = SessionConfig(
            workenvId = env.id,
            workspaceCwd = DEFAULT_WORKSPACE_CWD,
            workspaceBindingId = "bind-1",
        )
        val session = ChatSession(id = "s1", title = "t", assistantId = "a1", config = config)
        val assistant = Assistant(id = "a1", name = "A", avatar = "")
        val sessions = fakeSessionRepo(session)
        val assistants = fakeAssistantRepo(assistant)
        val selection = ChatSelection(fakeSelectionStore("a1", "s1"), sessions)

        val wsSource = WorkEnvWorkspaceSource(engine, sessions)
        val run = wsSource.open("s1", config)
        assertNotNull(run)
        val ctx = WorkEnvToolContext(engine, selection, assistants, sessions)
        val listTool = WorkEnvListFilesTool(ctx)
        val call = ToolCallContext(
            tool = listTool,
            name = listTool.definition.name,
            arguments = buildJsonObject {},
            sessionId = "s1",
            workspaceConfig = config,
            workspace = run,
        )

        val result = listTool.invoke(buildJsonObject {}, call)
        assertFalse(result.isError, "Expected success, got: ${result.text}")
        assertTrue(result.text.contains("hello.txt"), "Expected hello.txt in output: ${result.text}")

        // 真正发生目录变更时仍必须拦截
        val sub = File(projectDir, "sub").apply { mkdirs() }
        val drifted = call.copy(workspaceConfig = config.copy(workspaceCwd = sub.absolutePath))
        val rejected = listTool.invoke(buildJsonObject {}, drifted)
        assertTrue(rejected.isError)
        assertTrue(rejected.text.contains("工作目录已变更"), rejected.text)
    }

    @Test
    fun nativeAndHostShellBackendsRejectMissingCwdWithoutFallingBackToRoot(@TempDir temp: File) = runBlocking {
        val workspace = File(temp, "workspace").apply { mkdirs() }
        val missing = File(workspace, "missing")
        val fakeShell = File(temp, "fake-sh").apply {
            writeText("#!/bin/sh\n")
            setExecutable(true)
        }

        val androidBackend = AndroidNativeShellBackend(shellPath = fakeShell.absolutePath)
        assertThrows(WorkEnvShellException::class.java) {
            runBlocking {
                androidBackend.execute(
                    ShellExecRequest(
                        envId = "e1",
                        command = "pwd",
                        cwd = "/workspace/missing",
                        cwdFile = null,
                        timeoutMs = 5_000,
                        workspaceDir = workspace,
                        externalDir = null,
                        skillsDir = null,
                    ),
                )
            }
        }

        val linuxBackend = LinuxHostShellBackend(preferredShell = fakeShell)
        assertThrows(WorkEnvShellException::class.java) {
            runBlocking {
                linuxBackend.execute(
                    ShellExecRequest(
                        envId = "e1",
                        command = "pwd",
                        cwd = missing.absolutePath,
                        cwdFile = missing,
                        timeoutMs = 5_000,
                        workspaceDir = workspace,
                        externalDir = null,
                        skillsDir = null,
                    ),
                )
            }
        }

        val windowsBackend = WindowsHostShellBackend(preferredShell = fakeShell)
        assertThrows(WorkEnvShellException::class.java) {
            runBlocking {
                windowsBackend.execute(
                    ShellExecRequest(
                        envId = "e1",
                        command = "echo hi",
                        cwd = missing.absolutePath,
                        cwdFile = missing,
                        timeoutMs = 5_000,
                        workspaceDir = workspace,
                        externalDir = null,
                        skillsDir = null,
                    ),
                )
            }
        }
        Unit
    }

    @Test
    fun pathGuardAllowsChildrenUnderRootWithTrailingSeparator(@TempDir temp: File) {
        val fsRoot = temp.toPath().root.toFile().canonicalFile
        assertTrue(fsRoot.path.endsWith(File.separator), "Expected filesystem root to end with separator: ${fsRoot.path}")
        assertTrue(PathGuard.isInside(fsRoot, fsRoot))
        assertTrue(PathGuard.isInside(fsRoot, temp.canonicalFile))
        assertTrue(PathGuard.isInside(fsRoot, File(temp, "nested/file.txt").canonicalFile))
        assertNotNull(PathGuard.resolve(fsRoot, temp.canonicalFile.relativeTo(fsRoot).path))

        // 同前缀兄弟目录仍必须被拦截
        val appDir = File(temp, "app").apply { mkdirs() }.canonicalFile
        val siblingDir = File(temp, "app2").apply { mkdirs() }.canonicalFile
        assertFalse(PathGuard.isInside(appDir, siblingDir))
    }

    @Test
    fun unboundSessionExposesDefaultNativeCwdAndEnvironmentSummary(@TempDir temp: File) = runBlocking {
        val dataDir = File(temp, "data").apply { mkdirs() }
        val engine = HostWorkEnvFactory.create(dataDir)
        val config = SessionConfig(workenvId = "", workspaceCwd = DEFAULT_WORKSPACE_CWD)
        val session = ChatSession(id = "s-unbound", title = "t", assistantId = "a1", config = config)
        val sessions = fakeSessionRepo(session)

        val wsSource = WorkEnvWorkspaceSource(engine, sessions)
        val run = wsSource.open("s-unbound", config)
        assertNotNull(run, "Unbound session should open default native workspace")
        assertEquals(engine.defaultNativeRoots().paths.defaultCwd, run!!.cwd)
        assertTrue(run.files.isCurrent())

        val summary = run.files.environment(setOf("workenv_list_files", "workenv_shell"))
        assertTrue(summary.contains("默认工作目录=${run.cwd}"), summary)
        assertTrue(summary.contains("workenv_shell="), summary)
    }

    private fun fakeSessionRepo(session: ChatSession): SessionRepository =
        Proxy.newProxyInstance(
            SessionRepository::class.java.classLoader,
            arrayOf(SessionRepository::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getById" -> if (args?.firstOrNull() == session.id) session else null
                "observeById" -> flowOf(if (args?.firstOrNull() == session.id) session else null)
                "observeByAssistant" -> flowOf(listOf(session))
                else -> error("Unexpected SessionRepository call: ${method.name}")
            }
        } as SessionRepository

    private fun fakeAssistantRepo(assistant: Assistant): AssistantRepository =
        Proxy.newProxyInstance(
            AssistantRepository::class.java.classLoader,
            arrayOf(AssistantRepository::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getById" -> if (args?.firstOrNull() == assistant.id) assistant else null
                "assistantsSnapshot" -> listOf(assistant)
                "getAssistants" -> flowOf(listOf(assistant))
                else -> error("Unexpected AssistantRepository call: ${method.name}")
            }
        } as AssistantRepository

    private fun fakeSelectionStore(assistantId: String, sessionId: String): SelectionStore =
        object : SelectionStore {
            override val modelId: Flow<String> = flowOf("m1")
            override val assistantId: Flow<String> = flowOf(assistantId)
            override val sessionId: Flow<String> = flowOf(sessionId)
            override suspend fun setModelId(id: String) = Unit
            override suspend fun setAssistantId(id: String) = Unit
            override suspend fun setSessionId(id: String) = Unit
            override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) = Unit
            override fun startupSnapshot() = StartupSnapshot(modelId = "m1", assistantId = assistantId, sessionId = sessionId)
            override fun syncStartupMirror(snapshot: StartupSnapshot) = Unit
        }
}
