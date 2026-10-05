package com.mine.minechat.core.workenv.linuxenv

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 会话管理决策链（FakeSession + 假时钟，JVM 零进程）：
 * 会话复用 / 污染转单发+下条重建 / 连坏 3 次冷却 / 冷却届满重新给机会 / 闲置 TTL 收割。
 */
class ShellSessionManagerTest {

    private var clock = 1_000_000L
    private val manager = ShellSessionManager(now = { clock })

    private class FakeSession(var outcome: SessionOutcome) : CommandSession {
        var killed = false
        val commands = mutableListOf<String>()
        override val alive: Boolean get() = !killed
        override fun execute(command: String, timeoutMs: Long): SessionOutcome {
            commands += command
            return outcome
        }
        override fun kill() {
            killed = true
        }
    }

    private val ok = SessionOutcome(0, "hi", false, false, false)
    private val bad = SessionOutcome(-1, "", false, true, true)

    private fun oneShot(cmd: String, timeoutMs: Long) =
        ShellResult(7, "oneshot:$cmd", false, false, 1, ShellExecutor.MODE_ONESHOT)

    @Test
    fun `会话成功且复用_不重复建`() = runBlocking {
        val built = mutableListOf<FakeSession>()
        val result = manager.execute("e1", "ls", 30_000, { FakeSession(ok).also { built += it } }, ::oneShot)
        assertEquals(ShellExecutor.MODE_SESSION, result.mode)
        assertEquals(0, result.exit)
        assertEquals("hi", result.output)
        manager.execute("e1", "pwd", 30_000, { FakeSession(ok).also { built += it } }, ::oneShot)
        assertEquals(1, built.size)
        assertEquals(listOf("ls", "pwd"), built[0].commands)
    }

    @Test
    fun `污染当条转单发_会话被杀下条重建`() = runBlocking {
        val built = mutableListOf<FakeSession>()
        val first = manager.execute("e1", "hang", 30_000, { FakeSession(bad).also { built += it } }, ::oneShot)
        assertEquals(ShellExecutor.MODE_ONESHOT, first.mode)
        assertEquals("oneshot:hang", first.output)
        assertTrue(built[0].killed)
        val second = manager.execute("e1", "ls", 30_000, { FakeSession(ok).also { built += it } }, ::oneShot)
        assertEquals(2, built.size)
        assertEquals(ShellExecutor.MODE_SESSION, second.mode)
    }

    @Test
    fun `连坏三次进冷却期_不再建会话直接单发`() = runBlocking {
        var builds = 0
        repeat(3) {
            manager.execute("e1", "x", 30_000, { builds++; FakeSession(bad) }, ::oneShot)
        }
        assertEquals(3, builds)
        val fourth = manager.execute("e1", "x", 30_000, { builds++; FakeSession(ok) }, ::oneShot)
        assertEquals(3, builds) // 冷却中：builder 不再被调用
        assertEquals(ShellExecutor.MODE_ONESHOT, fourth.mode)
    }

    @Test
    fun `冷却届满_会话重新给机会`() = runBlocking {
        var builds = 0
        repeat(3) { manager.execute("e1", "x", 30_000, { builds++; FakeSession(bad) }, ::oneShot) }
        clock += 10 * 60_000L + 1
        val result = manager.execute("e1", "x", 30_000, { builds++; FakeSession(ok) }, ::oneShot)
        assertEquals(4, builds)
        assertEquals(ShellExecutor.MODE_SESSION, result.mode)
    }

    @Test
    fun `闲置超 TTL_收割旧会话重建`() = runBlocking {
        val built = mutableListOf<FakeSession>()
        manager.execute("e1", "ls", 30_000, { FakeSession(ok).also { built += it } }, ::oneShot)
        clock += 5 * 60_000L + 1
        manager.execute("e1", "ls", 30_000, { FakeSession(ok).also { built += it } }, ::oneShot)
        assertEquals(2, built.size)
        assertTrue(built[0].killed)
    }
}
