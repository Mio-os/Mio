package com.mine.minechat.core.workenv.linuxenv

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * 哨兵帧解析四态 + nonce 形态（纯函数钉死）+ EOF 哨兵回归（真进程；会话交互余项归 T19 真机）。
 */
class ShellSessionTest {

    private val prefix = "__MC_abc123__"

    @Test
    fun `整行哨兵解析出退出码`() {
        assertEquals(0, ShellSession.parseMarker("${prefix}0", prefix))
        assertEquals(127, ShellSession.parseMarker("${prefix}127", prefix))
    }

    @Test
    fun `行中夹带哨兵文本不误触发`() {
        assertNull(ShellSession.parseMarker("echo ${prefix}0", prefix))
        assertNull(ShellSession.parseMarker("${prefix}0 尾巴", prefix))
    }

    @Test
    fun `异 nonce 不误触发`() {
        assertNull(ShellSession.parseMarker("__MC_other__0", prefix))
    }

    @Test
    fun `数字缺失或畸形不误触发`() {
        assertNull(ShellSession.parseMarker(prefix, prefix))
        assertNull(ShellSession.parseMarker("${prefix}abc", prefix))
        assertNull(ShellSession.parseMarker("${prefix}-1", prefix))
    }

    @Test
    fun `nonce 十六位且每命令不同`() {
        val a = ShellSession.newNonce()
        val b = ShellSession.newNonce()
        assertEquals(16, a.length)
        assertTrue(a != b)
        assertTrue(a.all { it in '0'..'9' || it in 'a'..'f' })
    }

    /**
     * EOF 哨兵回归（2026-10-18 真机闪退：旧代码 finally 里 `lines.add(null)` 撞
     * LinkedBlockingQueue 的 null 禁令 → NPE 炸读行守护线程 → 未捕获异常杀进程）。
     * 手法：起一个**立即退出**的真进程（EOF 必达）+ 全局未捕获钩子——旧代码此测必失败。
     * 仅 Windows 跑（cmd 即进程；非 Windows 环境性跳过，同模块 symlink 例先例）。
     */
    @Test
    fun `EOF 哨兵不炸读行线程`() {
        assumeTrue(System.getProperty("os.name").lowercase().startsWith("windows"))
        val uncaught = mutableListOf<Throwable>()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught += e }
        try {
            val session = ShellSession(listOf("cmd", "/c", "type nul"), emptyMap())
            val deadline = System.currentTimeMillis() + 5_000
            while (session.alive && System.currentTimeMillis() < deadline) Thread.sleep(50)
            Thread.sleep(600) // 给 finally 的哨兵入队留窗口
            assertTrue(!session.alive, "会话应已死亡（进程即退）")
            assertTrue(uncaught.isEmpty(), "读行线程不应有未捕获异常（旧代码此处 NPE）：$uncaught")
            val outcome = session.execute("echo hi", 1_500)
            assertTrue(outcome.polluted, "死会话执行应判污染")
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previous)
        }
    }
}
