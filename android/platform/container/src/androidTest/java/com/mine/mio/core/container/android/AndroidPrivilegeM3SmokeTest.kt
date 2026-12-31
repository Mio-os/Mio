package com.mine.mio.core.container.android

import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mine.mio.core.model.AndroidPrivilegeTier
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

// M3 真机逻辑冒烟（纯只读验证，不驱动 UI）：验证免弹窗 screencap -p 无损 PNG 解码、wm size 与 dumpsys 前台读取。
@RunWith(AndroidJUnit4::class)
class AndroidPrivilegeM3SmokeTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun M3_Root免弹窗截屏与系统状态读取全链路() = runBlocking {
        val rootBackend = RootShellBackend()
        val probe = rootBackend.probe(forceRefresh = true)
        assumeTrue("当前设备未授予 Root 权限，跳过 M3 真机冒烟", probe.available)

        val manager = AndroidPrivilegeManager(ctx, rootBackend)
        val executor = AndroidPrivilegedShellExecutor(manager, rootBackend, adbExecutor = null)
        try {
            // 1. STANDARD 档必须拒绝执行
            manager.setConfiguredTier(AndroidPrivilegeTier.STANDARD)
            val (stdExit, stdBytes) = executor.execRawBytes("screencap -p")
            assertTrue("STANDARD 档应拒绝特权截屏", stdExit != 0 && stdBytes.isEmpty())

            // 2. ROOT 档：免弹窗 screencap -p 直接产出可解码 PNG
            manager.setConfiguredTier(AndroidPrivilegeTier.ROOT)
            val (exit, pngBytes) = executor.execRawBytes("screencap -p", timeoutMs = 10_000L)
            assertEquals("screencap -p 应成功退出", 0, exit)
            assertTrue("PNG 字节不应为空", pngBytes.size > 100)
            assertEquals(0x89.toByte(), pngBytes[0])
            assertEquals(0x50.toByte(), pngBytes[1])
            assertEquals(0x4E.toByte(), pngBytes[2])
            assertEquals(0x47.toByte(), pngBytes[3])

            val bmp = BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size)
            assertNotNull("screencap -p 应能解码为有效 Bitmap", bmp)
            println("DIAG m3 screencap: bytes=${pngBytes.size} size=${bmp!!.width}x${bmp.height}")
            assertTrue(bmp.width > 0 && bmp.height > 0)
            bmp.recycle()

            // 3. wm size 与 dumpsys 窗口信息可读
            val wm = executor.exec("wm size")
            println("DIAG m3 wm: exit=${wm.exitCode} out=${wm.output.trim()}")
            assertEquals(0, wm.exitCode)
            assertTrue(wm.output.contains("x"))

            val focus = executor.exec("dumpsys window displays | grep -E 'mCurrentFocus|mFocusedApp'")
            println("DIAG m3 focus: exit=${focus.exitCode} out=${focus.output.trim().take(120)}")
            assertEquals(0, focus.exitCode)
            assertTrue(focus.output.contains("/"))
        } finally {
            manager.setConfiguredTier(AndroidPrivilegeTier.STANDARD)
        }
    }
}
