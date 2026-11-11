package com.mine.minechat.core.workenv.linuxenv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch

// 会话管理决策链测试（FakeSession + 假时钟）：复用 / 污染降级 / 冷却 / TTL 收割。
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

    // busy 会话不被 TTL 收割（收割只在访问入口发生，命令在飞时锁被占）
    @Test
    fun `忙会话不被 TTL 收割`() = runBlocking {
        val busyManager = ShellSessionManager(now = { busyClock })
        val latch = CountDownLatch(1)
        val session = object : CommandSession {
            var killed = false
            override val alive: Boolean get() = !killed
            override fun execute(command: String, timeoutMs: Long): SessionOutcome {
                latch.await() // 模拟长命令在飞（阻塞 IO 线程）
                return ok
            }
            override fun kill() {
                killed = true
            }
        }
        val first = async(Dispatchers.IO) {
            busyManager.execute("e1", "long", 60_000, { session }, ::oneShot)
        }
        delay(100) // 让第一条命令拿到会话并阻塞在 execute
        busyClock += 10 * 60_000L // 时间推进远超 5min TTL
        val second = async(Dispatchers.IO) {
            busyManager.execute("e1", "next", 60_000, { session }, ::oneShot)
        }
        latch.countDown()
        first.await()
        val result = second.await()
        assertEquals(ShellExecutor.MODE_SESSION, result.mode) // 仍复用会话
        assertFalse(session.killed) // busy 期间没被收割/重建
    }

    // 取消线回归（2026-11-11 修「停止按钮对在跑的 shell 无效」）：线程中断（runInterruptible 打来）
    // 必须杀会话 + 收敛为取消上抛——绝不走「污染降级」，否则写命令会被单发重跑一遍（双执行）。
    @Test
    fun `线程中断杀会话上抛取消_绝不降级重跑`() = runBlocking {
        val session = object : CommandSession {
            var killed = false
            override val alive: Boolean get() = !killed
            override fun execute(command: String, timeoutMs: Long): SessionOutcome =
                throw InterruptedException("stop")
            override fun kill() {
                killed = true
            }
        }
        var oneShotRan = false
        val thrown = runCatching {
            manager.execute("e1", "write-cmd", 30_000, { session }) { _, _ ->
                oneShotRan = true
                oneShot("", 0)
            }
        }.exceptionOrNull()
        assertTrue(thrown is kotlinx.coroutines.CancellationException, "中断须收敛为取消上抛：$thrown")
        assertTrue(session.killed, "会话必须杀掉")
        assertFalse(oneShotRan, "取消绝不走降级重跑（写命令双执行）")
    }

    private var busyClock = 1_000_000L
}
