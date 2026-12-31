package com.mine.mio.core.container.android

import com.mine.mio.core.domain.privilege.AdbShellExecutor
import com.mine.mio.core.domain.privilege.AdbShellOutcome
import com.mine.mio.core.model.AndroidPrivilegeStatus
import com.mine.mio.core.model.AndroidPrivilegeTier
import com.mine.mio.core.container.env.HostPrivilegeGateway
import com.mine.mio.core.container.filecore.ContainerFileException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AndroidPrivilegedShellAndBridgeSecurityTest {

    private class FakeGateway(
        var tier: AndroidPrivilegeTier,
    ) : HostPrivilegeGateway {
        override fun configuredTier(): AndroidPrivilegeTier = tier
        override fun defaultShellTrack(): AndroidPrivilegeTier = tier
        override fun effectiveTier(): AndroidPrivilegeTier = tier
        override fun isAdbReady(): Boolean = tier.atLeast(AndroidPrivilegeTier.ADB)
        override fun isRootReady(): Boolean = tier == AndroidPrivilegeTier.ROOT
        override fun currentStatus(): AndroidPrivilegeStatus = AndroidPrivilegeStatus(
            configuredTier = tier,
            defaultShellTrack = tier,
            effectiveTier = tier,
            adbReady = isAdbReady(),
            rootAvailable = isRootReady(),
        )
    }

    @Test
    fun `T1-C4 AndroidPrivilegedShellExecutor enforces RootCommandGuard on ROOT and root-mode ADB`() = runBlocking {
        var adbCalls = 0
        val rootShizuku = object : AdbShellExecutor {
            override val ready: Boolean = true
            override val isRootUid: Boolean = true
            override suspend fun exec(command: String, cwd: String?, timeoutMs: Long): AdbShellOutcome {
                adbCalls++
                return AdbShellOutcome(0, "should-never-run")
            }
        }
        val gw = FakeGateway(AndroidPrivilegeTier.ROOT)
        val executor = AndroidPrivilegedShellExecutor(gw, RootShellBackend(), rootShizuku)

        val rootBlocked = executor.exec("rm -rf /")
        assertEquals(-1, rootBlocked.exitCode)
        assertTrue(rootBlocked.output.contains("防变砖护栏"), "expected RootCommandGuard on ROOT: ${rootBlocked.output}")
        assertEquals(0, adbCalls)

        gw.tier = AndroidPrivilegeTier.ADB
        val adbRootBlocked = executor.exec("dd if=/dev/zero of=/dev/block/sda")
        assertEquals(-1, adbRootBlocked.exitCode)
        assertTrue(adbRootBlocked.output.contains("防变砖护栏"), "expected RootCommandGuard on root-mode ADB: ${adbRootBlocked.output}")
        assertEquals(0, adbCalls)
    }

    @Test
    fun `T1-I6 Shizuku-as-Root falls back to adbExecutor when su binary is unavailable`() = runBlocking {
        var lastCmd: String? = null
        val rootShizuku = object : AdbShellExecutor {
            override val ready: Boolean = true
            override val isRootUid: Boolean = true
            override suspend fun exec(command: String, cwd: String?, timeoutMs: Long): AdbShellOutcome {
                lastCmd = command
                return AdbShellOutcome(0, "uid=0(root)")
            }
        }
        val gw = FakeGateway(AndroidPrivilegeTier.ROOT)
        val executor = AndroidPrivilegedShellExecutor(gw, RootShellBackend(), rootShizuku)

        val res = executor.exec("id")
        assertEquals(0, res.exitCode, "Shizuku-as-Root must fall back to adbExecutor when su is unavailable: ${res.output}")
        assertEquals("id", lastCmd)
        assertTrue(res.output.contains("uid=0"))
    }

    @Test
    fun `T1-C5 AndroidPrivilegedFileBridge protects Android mount aliases on delete and guards move`() {
        var adbCalls = 0
        val rootShizuku = object : AdbShellExecutor {
            override val ready: Boolean = true
            override val isRootUid: Boolean = true
            override suspend fun exec(command: String, cwd: String?, timeoutMs: Long): AdbShellOutcome {
                adbCalls++
                return AdbShellOutcome(0, "")
            }
        }
        val gw = FakeGateway(AndroidPrivilegeTier.ROOT)
        val bridge = AndroidPrivilegedFileBridge(gw, RootShellBackend(), rootShizuku)

        for (alias in listOf("/mnt/user/0/primary", "/data/media/0", "/storage/self/primary", "/system_ext", "/apex")) {
            val err = assertThrows(ContainerFileException::class.java, { bridge.delete(alias) }, "must block delete of $alias")
            assertTrue(err.message.orEmpty().contains("拒绝删除"), "expected protected delete guard for $alias, got: ${err.message}")
        }
        val mvSrcErr = assertThrows(ContainerFileException::class.java) {
            bridge.move("/system", "/data/local/tmp/moved_system")
        }
        assertTrue(mvSrcErr.message.orEmpty().contains("拒绝移动"), "expected protected move guard, got: ${mvSrcErr.message}")
        val mvDstErr = assertThrows(ContainerFileException::class.java) {
            bridge.move("/data/local/tmp/foo", "/storage/emulated/0")
        }
        assertTrue(mvDstErr.message.orEmpty().contains("拒绝移动"), "expected protected move dst guard, got: ${mvDstErr.message}")
        assertEquals(0, adbCalls, "protected delete/move guards must reject BEFORE executing shell")
    }
}
