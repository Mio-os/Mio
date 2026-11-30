package com.mine.mio.core.workenv.sandbox

import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.workenv.env.HostBinaryLocator
import com.mine.mio.core.workenv.env.HostWorkEnvFactory
import com.mine.mio.core.workenv.env.ShellBackend
import com.mine.mio.core.workenv.env.ShellExecRequest
import com.mine.mio.core.workenv.env.ShellTarget
import com.mine.mio.core.workenv.linuxenv.ShellResult
import com.mine.mio.core.workenv.linuxenv.WorkEnvShellException
import com.mine.mio.core.workenv.process.ShellLaunchSpec
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class DesktopSandboxBackendsTest {

    private val stubNative = object : ShellBackend {
        override val id: String = "stub_native"
        override val shellDisplayName: String = "stub"
        override val supportsContainer: Boolean = false
        override fun isAvailable(envId: String): Boolean = true
        override fun prepareLaunch(request: ShellExecRequest): ShellLaunchSpec =
            ShellLaunchSpec(listOf("/bin/sh", "-c", request.command), emptyMap(), request.workspaceDir, "stub")
        override suspend fun execute(request: ShellExecRequest): ShellResult =
            ShellResult(0, "ok", false, false, 1L, "stub")
    }

    private val emptyLocator = object : HostBinaryLocator {
        override fun locate(tool: String): File? = null
    }

    private fun req(command: String, workspace: File, cwdFile: File? = workspace): ShellExecRequest =
        ShellExecRequest(
            envId = "env-1",
            command = command,
            cwd = ".",
            cwdFile = cwdFile,
            timeoutMs = 10_000L,
            workspaceDir = workspace,
            externalDir = null,
            skillsDir = null,
            target = ShellTarget.CONTAINER,
        )

    @Test
    fun `DesktopSandboxFactory dispatches per HostPlatform cleanly`() {
        assertNull(DesktopSandboxFactory.create(HostPlatform.ANDROID, stubNative, emptyLocator))
        assertTrue(DesktopSandboxFactory.create(HostPlatform.WINDOWS, stubNative, emptyLocator) is WindowsSandboxShellBackend)
        assertTrue(DesktopSandboxFactory.create(HostPlatform.LINUX, stubNative, emptyLocator, osName = "Linux") is BwrapShellBackend)
        assertTrue(DesktopSandboxFactory.create(HostPlatform.LINUX, stubNative, emptyLocator, osName = "Mac OS X") is SeatbeltShellBackend)
    }

    @Test
    fun `BwrapShellBackend wraps argv with ro root, rw workspace, hidden ssh, and scrubbed env`(@TempDir tempDir: File) {
        val fakeBwrap = File(tempDir, "bwrap").apply { writeText("#!/bin/sh\n"); setExecutable(true) }
        val home = File(tempDir, "home").apply { mkdirs() }
        val sshDir = File(home, ".ssh").apply { mkdirs() }
        val workspace = File(tempDir, "ws").apply { mkdirs() }

        val backend = BwrapShellBackend(
            nativeBackend = stubNative,
            locator = emptyLocator,
            bwrapOverride = fakeBwrap,
            homeDirProvider = { home },
        )
        assertTrue(backend.isAvailable("env-1"))
        val spec = backend.prepareLaunch(req("echo hi", workspace))
        assertEquals(fakeBwrap.absolutePath, spec.argv.first())
        assertTrue("--ro-bind" in spec.argv)
        assertTrue("--die-with-parent" in spec.argv)
        assertTrue(workspace.canonicalFile.absolutePath in spec.argv)
        assertTrue(sshDir.canonicalFile.absolutePath in spec.argv)
        assertTrue("--unsetenv" in spec.argv && "OPENAI_API_KEY" in spec.argv)
        assertEquals("linux_bwrap", spec.mode)
    }

    @Test
    fun `SeatbeltShellBackend profile restricts writes to workspace and denies sensitive home reads`(@TempDir tempDir: File) {
        val home = File(tempDir, "home").apply { mkdirs() }
        val workspace = File(tempDir, "ws").apply { mkdirs() }
        val backend = SeatbeltShellBackend(stubNative, homeDirProvider = { home })
        val profile = backend.buildProfile(workspace, home)
        assertTrue("(deny file-write*)" in profile)
        assertTrue(workspace.absolutePath.replace("\\", "\\\\") in profile)
        assertTrue("(deny file-read*" in profile && ".ssh" in profile)
    }

    @Test
    fun `WindowsSandboxShellBackend blocks escaped cwd, redirects TEMP, and scrubs secrets`(@TempDir tempDir: File) {
        val workspace = File(tempDir, "ws").apply { mkdirs() }
        val outside = File(tempDir, "outside").apply { mkdirs() }
        val backend = WindowsSandboxShellBackend(stubNative)

        val spec = backend.prepareLaunch(req("echo ok", workspace))
        assertEquals("windows_sandbox", spec.mode)
        assertEquals("windows_restricted", spec.env["MIO_SANDBOX"])
        assertTrue(spec.env["TEMP"]!!.startsWith(workspace.canonicalFile.path))
        assertTrue("OPENAI_API_KEY" in spec.unsetEnv)
        assertTrue(spec.argv.none { it.contains("Remove-Item") })

        assertThrows(WorkEnvShellException::class.java) {
            backend.prepareLaunch(req("echo bad", workspace, cwdFile = outside))
        }
    }

    @Test
    fun `WindowsSandboxShellBackend preserves cmd_exe command intact and scrubs env via unsetEnv`(@TempDir tempDir: File) {
        val workspace = File(tempDir, "ws").apply { mkdirs() }
        val cmdStub = object : ShellBackend {
            override val id: String = "windows_cmd"
            override val shellDisplayName: String = "cmd.exe"
            override val supportsContainer: Boolean = false
            override fun isAvailable(envId: String): Boolean = true
            override fun prepareLaunch(request: ShellExecRequest): ShellLaunchSpec =
                ShellLaunchSpec(listOf("cmd.exe", "/c", request.command), emptyMap(), request.workspaceDir, "windows_cmd")
            override suspend fun execute(request: ShellExecRequest): ShellResult =
                ShellResult(0, "ok", false, false, 1L, "windows_cmd")
        }
        val backend = WindowsSandboxShellBackend(cmdStub)
        val spec = backend.prepareLaunch(req("echo hi", workspace))
        assertEquals(listOf("cmd.exe", "/c", "echo hi"), spec.argv)
        assertTrue("OPENAI_API_KEY" in spec.unsetEnv)
        assertTrue("GITHUB_TOKEN" in spec.unsetEnv)
    }

    @Test
    fun `HostWorkEnvFactory auto-populates containerBackend slot without server config changes`(@TempDir tempDir: File) {
        val engine = HostWorkEnvFactory.create(baseDir = tempDir, platform = HostPlatform.WINDOWS)
        assertTrue(engine.shellRouter.containerBackend is WindowsSandboxShellBackend)
        assertTrue(engine.shellRouter.supportsContainer)
    }
}
