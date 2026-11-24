package com.mine.mio.core.workenv.linuxenv

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 后台作业注册表测试：启动/完成/失败/超时/未知 id 各态（假执行体 + 临时目录，JVM 零进程）。
class BackgroundJobRegistryTest {

    private val tmpDir: Path = Files.createTempDirectory("bgtest")

    private fun registry() = BackgroundJobRegistry(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        now = { 1_000L },
    )

    private fun outputFor(id: String) = tmpDir.resolve("bg/$id.log").toFile()

    private fun ok(output: String) = ShellResult(0, output, false, false, 10, ShellExecutor.MODE_ONESHOT)

    private fun awaitDone(reg: BackgroundJobRegistry, id: String): BackgroundJob = runBlocking {
        withTimeout(2_000) {
            while (true) {
                val job = reg.find(id) ?: error("job lost")
                if (job.state != BackgroundJobState.RUNNING) return@withTimeout job
                delay(5)
            }
            error("unreachable")
        }
    }

    @Test
    fun `启动即回 running 且完成落盘`() {
        val reg = registry()
        val job = reg.start("e1", "make -j8", ::outputFor) { ok("build ok") }

        assertEquals(BackgroundJobState.RUNNING, job.state) // 启动瞬间立即返回
        assertTrue(job.id.startsWith("bg-"))
        val done = awaitDone(reg, job.id)
        assertEquals(BackgroundJobState.FINISHED, done.state)
        assertEquals(0, done.exit)
        assertEquals("build ok", done.outputFile.readText())
    }

    @Test
    fun `执行异常归 failed 且原因可读`() {
        val reg = registry()
        val job = reg.start("e1", "boom", ::outputFor) { error("镜像损坏") }

        val done = awaitDone(reg, job.id)
        assertEquals(BackgroundJobState.FAILED, done.state)
        assertTrue("镜像损坏" in (done.error ?: ""))
    }

    @Test
    fun `超时归 failed 且保留超时前输出`() {
        val reg = registry()
        val job = reg.start("e1", "sleep 999", ::outputFor) {
            ShellResult(124, "partial output", false, true, 10, ShellExecutor.MODE_ONESHOT)
        }

        val done = awaitDone(reg, job.id)
        assertEquals(BackgroundJobState.FAILED, done.state)
        assertTrue("超时" in (done.error ?: ""))
        assertEquals("partial output", done.outputFile.readText()) // 部分输出不丢
    }

    @Test
    fun `未知作业返回 null`() {
        val reg = registry()
        assertNull(reg.find("bg-nope"))
    }

    @Test
    fun `截断标记透传`() {
        val reg = registry()
        val job = reg.start("e1", "big", ::outputFor) {
            ShellResult(0, "x".repeat(10), true, false, 10, ShellExecutor.MODE_ONESHOT)
        }

        assertTrue(awaitDone(reg, job.id).truncated)
    }

    @Test
    fun `取消运行中作业转 cancelled`() {
        val reg = registry()
        val job = reg.start("e1", "sleep 999", ::outputFor) {
            delay(60_000) // 挂起直到被 cancel
            ok("never")
        }
        // 等作业真正开始跑（取消需要 running 登记）
        runBlocking { delay(20) }
        reg.cancel(job.id)

        val done = awaitDone(reg, job.id)
        assertEquals(BackgroundJobState.CANCELLED, done.state)
    }

    @Test
    fun `取消已结束作业幂等`() {
        val reg = registry()
        val job = reg.start("e1", "done", ::outputFor) { ok("ok") }
        val finished = awaitDone(reg, job.id)

        assertTrue(reg.cancel(job.id)?.state == BackgroundJobState.FINISHED)
        assertTrue(finished.state == BackgroundJobState.FINISHED)
    }

    @Test
    fun `取消未知作业返回 null`() {
        assertNull(registry().cancel("bg-nope"))
    }

    @Test
    fun `状态流随启动与终态发布快照`() {
        val reg = registry()
        val job = reg.start("e1", "make -j8", ::outputFor) { ok("done") }

        // 启动即发布 RUNNING 快照
        assertEquals(BackgroundJobState.RUNNING, reg.snapshots.value[job.id]?.state)
        awaitDone(reg, job.id)

        // 终态发布后快照与 find 同步
        val published = runBlocking {
            withTimeout(2_000) {
                while (reg.snapshots.value[job.id]?.state == BackgroundJobState.RUNNING) delay(5)
                reg.snapshots.value[job.id]
            }
        }
        assertEquals(BackgroundJobState.FINISHED, published?.state)
        assertEquals("make -j8", published?.command)
    }

    @Test
    fun `多个作业快照全量可见`() {
        val reg = registry()
        val a = reg.start("e1", "a", ::outputFor) { ok("a") }
        val b = reg.start("e2", "b", ::outputFor) { ok("b") }

        assertEquals(2, reg.snapshots.value.size)
        assertEquals("e1", reg.snapshots.value[a.id]?.envId)
        assertEquals("e2", reg.snapshots.value[b.id]?.envId)
    }

    // ---- 终态回调（onSettled）：三种终态都带终态作业回调一次，状态提交之后才回调 ----

    // 回调写在注册表协程线程、测试线程轮询读——AtomicReference 保可见性
    private fun awaitSettled(settled: () -> BackgroundJob?): BackgroundJob = runBlocking {
        withTimeout(2_000) {
            while (true) {
                settled()?.let { return@withTimeout it }
                delay(5)
            }
            error("unreachable")
        }
    }

    @Test
    fun `终态回调带完成态作业`() {
        val reg = registry()
        val settled = AtomicReference<BackgroundJob?>()
        val job = reg.start("e1", "make", ::outputFor, onSettled = { settled.set(it) }) { ok("done") }

        val done = awaitSettled { settled.get() }
        assertEquals(BackgroundJobState.FINISHED, done.state)
        assertEquals(job.id, done.id)
        assertEquals("done", done.outputFile.readText()) // 回调时输出已落盘
    }

    @Test
    fun `终态回调带失败态作业`() {
        val reg = registry()
        val settled = AtomicReference<BackgroundJob?>()
        val job = reg.start("e1", "boom", ::outputFor, onSettled = { settled.set(it) }) { error("镜像损坏") }

        val done = awaitSettled { settled.get() }
        assertEquals(BackgroundJobState.FAILED, done.state)
        assertEquals(job.id, done.id)
        assertTrue("镜像损坏" in (done.error ?: ""))
    }

    @Test
    fun `终态回调带取消态作业`() {
        val reg = registry()
        val settled = AtomicReference<BackgroundJob?>()
        val job = reg.start("e1", "sleep 999", ::outputFor, onSettled = { settled.set(it) }) {
            delay(60_000) // 挂起直到被 cancel
            ok("never")
        }
        runBlocking { delay(20) }
        reg.cancel(job.id)

        val done = awaitSettled { settled.get() }
        assertEquals(BackgroundJobState.CANCELLED, done.state)
        assertEquals(job.id, done.id)
    }

    @Test
    fun `协程未起跑前取消仍落 cancelled 并触发一次终态回调`() {
        val queue = ArrayDeque<Runnable>()
        val dispatcher = object : kotlinx.coroutines.CoroutineDispatcher() {
            override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
                queue.addLast(block)
            }
        }
        val reg = BackgroundJobRegistry(scope = CoroutineScope(SupervisorJob() + dispatcher), now = { 2_000L })
        val callbacks = java.util.concurrent.atomic.AtomicInteger(0)
        val job = reg.start("e1", "never-run", ::outputFor, onSettled = { callbacks.incrementAndGet() }) {
            ok("unreachable")
        }
        reg.cancel(job.id)
        while (queue.isNotEmpty()) queue.removeFirst().run()

        assertEquals(BackgroundJobState.CANCELLED, reg.find(job.id)?.state)
        assertEquals(BackgroundJobState.CANCELLED, reg.snapshots.value[job.id]?.state)
        assertEquals(1, callbacks.get())
    }
}
