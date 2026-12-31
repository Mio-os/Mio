package com.mine.mio.core.mobile

import com.mine.mio.core.device.DeviceOpResult
import com.mine.mio.core.domain.privilege.AdbShellExecutor
import com.mine.mio.core.domain.privilege.AdbShellOutcome
import com.mine.mio.core.domain.privilege.PrivilegedShellExecutor
import com.mine.mio.core.model.AndroidPrivilegeTier
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidDevicePrivilegeFallbackTest {

    @Test
    fun serviceDisabledHint_pointsToCurrentPermissionsScreen() {
        assertTrue(MobileBridge.SERVICE_DISABLED_HINT.contains("设置 → 权限 → 无障碍服务"))
        assertFalse(MobileBridge.SERVICE_DISABLED_HINT.contains("Mobile use"))
        assertFalse(MobileBridge.SERVICE_DISABLED_HINT.contains("右上角设置"))
    }

    @Test
    fun standardTier_blocksPrivilegedShellEvenWhenAdbReady_andPointsToPermissionsScreen() = runBlocking {
        val fakeAdb = object : AdbShellExecutor {
            override val ready: Boolean = true
            override val isRootUid: Boolean = false
            override suspend fun exec(command: String, cwd: String?, timeoutMs: Long) =
                AdbShellOutcome(0, "should-not-run")
        }
        val standardShell = object : PrivilegedShellExecutor {
            override fun effectiveTier(): AndroidPrivilegeTier = AndroidPrivilegeTier.STANDARD
            override suspend fun exec(command: String, timeoutMs: Long) = AdbShellOutcome(0, "")
            override suspend fun execRawBytes(command: String, timeoutMs: Long) = 0 to ByteArray(0)
        }
        val fallback = AndroidDevicePrivilegeFallback(fakeAdb, standardShell)
        assertFalse("STANDARD tier must not bypass privilege check via adb.ready", fallback.hasPrivilegedShell())
        assertEquals("标准", fallback.channelLabel())

        val dumpRes = fallback.dumpUiXml(1024)
        assertTrue(dumpRes is DeviceOpResult.Err)
        val errMsg = (dumpRes as DeviceOpResult.Err).message
        assertTrue(errMsg, errMsg.contains("设置 → 权限"))
        assertFalse(errMsg, errMsg.contains("右上角"))
        assertFalse(errMsg, errMsg.contains("本地工具"))

        val execRes = fallback.exec("id")
        assertEquals(-1, execRes.exitCode)
        assertTrue(execRes.output, execRes.output.contains("设置 → 权限"))
    }

    @Test
    fun adbAndRootTiers_enablePrivilegedShellAndRouteToPrivilegedExecutor() = runBlocking {
        val fakeAdb = object : AdbShellExecutor {
            override val ready: Boolean = false
            override val isRootUid: Boolean = false
            override suspend fun exec(command: String, cwd: String?, timeoutMs: Long) =
                AdbShellOutcome(-1, "adb-not-used")
        }
        var currentTier = AndroidPrivilegeTier.ADB
        val privExec = object : PrivilegedShellExecutor {
            override fun effectiveTier(): AndroidPrivilegeTier = currentTier
            override suspend fun exec(command: String, timeoutMs: Long) =
                AdbShellOutcome(0, "ok:${currentTier.name}:$command")
            override suspend fun execRawBytes(command: String, timeoutMs: Long) = 0 to ByteArray(0)
        }
        val fallback = AndroidDevicePrivilegeFallback(fakeAdb, privExec)

        assertTrue(fallback.hasPrivilegedShell())
        assertEquals("ADB", fallback.channelLabel())
        assertEquals("ok:ADB:id", fallback.exec("id").output)

        currentTier = AndroidPrivilegeTier.ROOT
        assertTrue(fallback.hasPrivilegedShell())
        assertEquals("Root", fallback.channelLabel())
        assertEquals("ok:ROOT:id", fallback.exec("id").output)
    }

    @Test
    fun parseForegroundComponent_parsesWindowAndActivityDumps() {
        val winOut = "  mCurrentFocus=Window{fa0b0ca u0 com.topjohnwu.magisk/com.topjohnwu.magisk.ui.MainActivity}\n"
        assertEquals(
            "com.topjohnwu.magisk" to "com.topjohnwu.magisk.ui.MainActivity",
            AndroidDevicePrivilegeFallback.parseForegroundComponent(winOut),
        )

        val shortAct = "  mResumedActivity: ActivityRecord{abc u0 com.mine.mio/.MainActivity t12}"
        assertEquals(
            "com.mine.mio" to "com.mine.mio.MainActivity",
            AndroidDevicePrivilegeFallback.parseForegroundComponent(shortAct),
        )

        assertNull(AndroidDevicePrivilegeFallback.parseForegroundComponent("mCurrentFocus=null"))
    }

    @Test
    fun parseWmSize_prefersOverrideOverPhysical() {
        assertEquals(
            1080 to 2400,
            AndroidDevicePrivilegeFallback.parseWmSize("Physical size: 1080x2400\n"),
        )
        assertEquals(
            720 to 1600,
            AndroidDevicePrivilegeFallback.parseWmSize("Physical size: 1080x2400\nOverride size: 720x1600\n"),
        )
        assertNull(AndroidDevicePrivilegeFallback.parseWmSize("unknown"))
    }

    @Test
    fun nullPrivilegedShell_failsClosedEvenWhenAdbReady() = runBlocking {
        var adbCalled = 0
        val fakeAdb = object : AdbShellExecutor {
            override val ready: Boolean = true
            override val isRootUid: Boolean = false
            override suspend fun exec(command: String, cwd: String?, timeoutMs: Long): AdbShellOutcome {
                adbCalled++
                return AdbShellOutcome(0, "should-not-run")
            }
        }
        val fallback = AndroidDevicePrivilegeFallback(fakeAdb, privilegedShell = null)
        assertFalse("T1-I7: null privilegedShell must fail closed", fallback.hasPrivilegedShell())
        assertEquals("标准", fallback.channelLabel())
        val execRes = fallback.exec("id")
        assertEquals(-1, execRes.exitCode)
        assertEquals(0, adbCalled)
    }
}
