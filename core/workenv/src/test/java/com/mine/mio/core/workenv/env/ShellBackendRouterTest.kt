package com.mine.mio.core.workenv.env

import com.mine.mio.core.workenv.linuxenv.ShellResult
import com.mine.mio.core.workenv.linuxenv.WorkEnvShellException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class ShellBackendRouterTest {

    @TempDir
    lateinit var tempDir: File

    private class FakeBackend(
        override val id: String,
        override val shellDisplayName: String,
        override val supportsContainer: Boolean,
        var available: Boolean,
    ) : ShellBackend {
        override fun isAvailable(envId: String): Boolean = available
        override suspend fun execute(request: ShellExecRequest): ShellResult = ShellResult(
            exit = 0,
            output = "ran:$id:${request.command}",
            truncated = false,
            timedOut = false,
            elapsedMs = 1L,
            mode = id,
        )
    }

    private fun req(target: ShellTarget, envId: String = "env-1") = ShellExecRequest(
        envId = envId,
        command = "whoami",
        cwd = tempDir.path,
        cwdFile = tempDir,
        timeoutMs = 5_000L,
        workspaceDir = tempDir,
        externalDir = null,
        skillsDir = null,
        target = target,
    )

    @Test
    fun `三端统一默认原生：Android 即使已装 proot 容器，缺省仍走原生，显式 target=container 进入 proot`() = runBlocking {
        val native = FakeBackend("android_native", "Android sh (Toybox)", supportsContainer = false, available = true)
        val proot = FakeBackend("android_proot", "sh (proot)", supportsContainer = true, available = true)
        val router = ShellBackendRouter(native, proot, preferContainerWhenAvailable = false)

        // 默认（auto）走原生
        assertEquals(ShellTarget.NATIVE, router.resolveEffectiveTarget("env-1", ShellTarget.AUTO))
        assertEquals("ran:android_native:whoami", router.execute(req(ShellTarget.AUTO)).output)
        // 显式指定 target=container 才进 proot 容器
        assertEquals("ran:android_proot:whoami", router.execute(req(ShellTarget.CONTAINER)).output)
        assertTrue(router.describeTargets("env-1").contains("native=Android sh (Toybox)（默认）"))
        assertTrue(router.describeTargets("env-1").contains("显式传 target=container 进入"))
    }

    @Test
    fun `未绑定工作区时默认走原生，显式 target=container 返回未绑定提示`() = runBlocking {
        val native = FakeBackend("android_native", "Android sh (Toybox)", supportsContainer = false, available = true)
        val proot = FakeBackend("android_proot", "sh (proot)", supportsContainer = true, available = true)
        val router = ShellBackendRouter(native, proot)

        assertEquals("ran:android_native:whoami", router.execute(req(ShellTarget.AUTO, envId = "")).output)
        assertEquals("ran:android_native:whoami", router.execute(req(ShellTarget.NATIVE, envId = "")).output)
        assertTrue(router.describeTargets("").contains("需先绑定工作区"))

        val ex = assertThrows(WorkEnvShellException::class.java) {
            runBlocking { router.execute(req(ShellTarget.CONTAINER, envId = "")) }
        }
        assertTrue(ex.message.orEmpty().contains("未绑定工作区"))
        assertTrue(ex.message.orEmpty().contains("target=native"))
    }

    @Test
    fun `未配置容器后端时显式 target=container 返回清晰可读错误且枚举不含 container`() {
        val native = FakeBackend("linux_host", "bash", supportsContainer = false, available = true)
        val router = ShellBackendRouter(native, containerBackend = null)
        assertEquals(listOf("auto", "native"), router.supportedTargetWires())

        val ex = assertThrows(WorkEnvShellException::class.java) {
            runBlocking { router.execute(req(ShellTarget.CONTAINER)) }
        }
        assertTrue(ex.message.orEmpty().contains("target=native"))

        val withContainer = ShellBackendRouter(native, containerBackend = FakeBackend("proot", "sh (proot)", true, true))
        assertEquals(listOf("auto", "native", "container"), withContainer.supportedTargetWires())
    }

    @Test
    fun `ShellTarget 解析与审批标签准确区分原生与容器`() {
        assertEquals(ShellTarget.AUTO, ShellTarget.parse(null))
        assertEquals(ShellTarget.AUTO, ShellTarget.parse(""))
        assertEquals(ShellTarget.AUTO, ShellTarget.parse("AUTO"))
        assertEquals(ShellTarget.NATIVE, ShellTarget.parse("native"))
        assertEquals(ShellTarget.CONTAINER, ShellTarget.parse("container"))
        assertNull(ShellTarget.parse("docker"))

        val native = FakeBackend("android_native", "Android sh (Toybox)", supportsContainer = false, available = true)
        val proot = FakeBackend("android_proot", "sh (proot)", supportsContainer = true, available = true)
        val router = ShellBackendRouter(native, proot)
        assertTrue(router.approvalLabel(ShellTarget.AUTO).contains("原生环境"))
        assertTrue(router.approvalLabel(ShellTarget.NATIVE).contains("原生环境"))
        assertTrue(router.approvalLabel(ShellTarget.CONTAINER).contains("容器环境"))
    }
}
