package com.mine.mio.core.workenv.env

import com.mine.mio.core.model.AndroidPrivilegeStatus
import com.mine.mio.core.model.AndroidPrivilegeTier
import com.mine.mio.core.workenv.linuxenv.ShellResult
import com.mine.mio.core.workenv.linuxenv.WorkEnvShellException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class ShellBackendRouterPrivilegeTest {

    private class FakeBackend(
        override val id: String,
        override val shellDisplayName: String,
        private val ready: Boolean = true,
    ) : ShellBackend {
        override val supportsContainer: Boolean = false
        var lastCommand: String? = null
        override fun isAvailable(envId: String): Boolean = ready
        override suspend fun execute(request: ShellExecRequest): ShellResult {
            lastCommand = request.command
            return ShellResult(
                exit = 0,
                output = "ok:$id:${request.command}",
                truncated = false,
                timedOut = false,
                elapsedMs = 1L,
                mode = id,
            )
        }
    }

    private class FakeGateway(
        var configured: AndroidPrivilegeTier = AndroidPrivilegeTier.STANDARD,
        var defaultTrack: AndroidPrivilegeTier = AndroidPrivilegeTier.STANDARD,
        var adbReady: Boolean = true,
        var rootReady: Boolean = true,
    ) : HostPrivilegeGateway {
        override fun configuredTier(): AndroidPrivilegeTier = configured
        override fun defaultShellTrack(): AndroidPrivilegeTier = defaultTrack
        override fun effectiveTier(): AndroidPrivilegeTier = when {
            configured == AndroidPrivilegeTier.ROOT && rootReady -> AndroidPrivilegeTier.ROOT
            configured.atLeast(AndroidPrivilegeTier.ADB) && adbReady -> AndroidPrivilegeTier.ADB
            else -> AndroidPrivilegeTier.STANDARD
        }
        override fun isAdbReady(): Boolean = configured.atLeast(AndroidPrivilegeTier.ADB) && adbReady
        override fun isRootReady(): Boolean = configured.atLeast(AndroidPrivilegeTier.ROOT) && rootReady
        override fun currentStatus(): AndroidPrivilegeStatus = AndroidPrivilegeStatus(
            configuredTier = configured,
            defaultShellTrack = defaultTrack,
            effectiveTier = effectiveTier(),
            adbReady = adbReady,
            rootAvailable = rootReady,
        )
    }

    private fun request(command: String, target: ShellTarget) = ShellExecRequest(
        envId = "",
        command = command,
        cwd = "/tmp",
        cwdFile = null,
        timeoutMs = 5_000L,
        workspaceDir = File("."),
        externalDir = null,
        skillsDir = null,
        target = target,
    )

    @Test
    fun `RootCommandGuard 拦毁机命令且放行正常系统运维`() {
        assertNotNull(RootCommandGuard.blockReason("rm -rf /"))
        assertNotNull(RootCommandGuard.blockReason("rm -rf /system"))
        assertNotNull(RootCommandGuard.blockReason("rm -rf /data/*"))
        assertNotNull(RootCommandGuard.blockReason("dd if=/dev/zero of=/dev/block/sda bs=1m"))
        assertNotNull(RootCommandGuard.blockReason("mkfs.ext4 /dev/block/mmcblk0p1"))
        assertNotNull(RootCommandGuard.blockReason("echo 1 > /dev/block/sda1"))

        assertNull(RootCommandGuard.blockReason("id"))
        assertNull(RootCommandGuard.blockReason("rm -rf /data/local/tmp/mio_test"))
        assertNull(RootCommandGuard.blockReason("pm list packages"))
        assertNull(RootCommandGuard.blockReason("dumpsys window windows"))
        assertNull(RootCommandGuard.blockReason("cat /proc/meminfo"))
    }

    @Test
    fun `STANDARD 档拦截显式 adb 与 root 请求，auto 走 native`() = runBlocking {
        val native = FakeBackend("native", "Android sh")
        val adb = FakeBackend("adb", "Shizuku ADB")
        val root = FakeBackend("root", "Root (Magisk)")
        val gateway = FakeGateway(configured = AndroidPrivilegeTier.STANDARD)
        val router = ShellBackendRouter(native, null, adb, root, privilegeGateway = gateway)

        assertEquals(ShellTarget.NATIVE, router.resolveEffectiveTarget("", ShellTarget.AUTO))
        assertEquals("ok:native:id", router.execute(request("id", ShellTarget.AUTO)).output)
        assertEquals(listOf("auto", "native"), router.supportedTargetWires())
        val targetsDesc = router.describeTargets("")
        assertTrue(!targetsDesc.contains("adb=") && !targetsDesc.contains("root=") && !targetsDesc.contains("未开启特权开关"), targetsDesc)
        val adbErr = assertThrows(WorkEnvShellException::class.java) {
            runBlocking { router.execute(request("id", ShellTarget.ADB)) }
        }
        assertTrue(adbErr.message.orEmpty().contains("设置 → 权限"), adbErr.message)
        assertTrue(adbErr.message.orEmpty().contains("target=native"), adbErr.message)
        val rootErr = assertThrows(WorkEnvShellException::class.java) {
            runBlocking { router.execute(request("id", ShellTarget.ROOT)) }
        }
        assertTrue(rootErr.message.orEmpty().contains("设置 → 权限"), rootErr.message)
        assertTrue(rootErr.message.orEmpty().contains("target=native"), rootErr.message)
    }

    @Test
    fun `用户将全局默认执行轨设为 ADB 或 ROOT 时 auto 自动路由且受 configuredTier 钳制`() = runBlocking {
        val native = FakeBackend("native", "Android sh")
        val adb = FakeBackend("adb", "Shizuku ADB")
        val root = FakeBackend("root", "Root (Magisk)")
        val gateway = FakeGateway(
            configured = AndroidPrivilegeTier.ADB,
            defaultTrack = AndroidPrivilegeTier.ROOT, // 超出 configured，应被钳到 ADB
        )
        val router = ShellBackendRouter(native, null, adb, root, privilegeGateway = gateway)

        assertEquals(ShellTarget.ADB, router.resolveEffectiveTarget("", ShellTarget.AUTO))
        assertEquals("ok:adb:id", router.execute(request("id", ShellTarget.AUTO)).output)
        assertTrue(router.approvalLabel(ShellTarget.AUTO).contains("uid=2000"))

        gateway.configured = AndroidPrivilegeTier.ROOT
        gateway.defaultTrack = AndroidPrivilegeTier.ROOT
        assertEquals(ShellTarget.ROOT, router.resolveEffectiveTarget("", ShellTarget.AUTO))
        assertEquals("ok:root:id", router.execute(request("id", ShellTarget.AUTO)).output)
        assertTrue(router.approvalLabel(ShellTarget.AUTO).contains("uid=0"))
        assertTrue(router.describeTargets("").contains("root=Root (Magisk)（默认，uid=0）"))

        // auto 落到 ROOT 时同样受防变砖护栏约束
        assertThrows(WorkEnvShellException::class.java) {
            runBlocking { router.execute(request("rm -rf /", ShellTarget.AUTO)) }
        }
    }
}
