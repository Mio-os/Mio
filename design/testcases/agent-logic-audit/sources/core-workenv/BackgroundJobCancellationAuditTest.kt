package com.mine.mio.core.workenv.linuxenv

import java.io.File
import java.util.ArrayDeque
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class BackgroundJobCancellationAuditTest {
    @TempDir
    lateinit var temporary: File

    @Test
    fun `cancelling before execution starts still publishes a terminal state`() {
        val tasks = ArrayDeque<Runnable>()
        val dispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) { tasks.addLast(block) }
        }
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val registry = BackgroundJobRegistry(scope = scope, now = { 1000L })
        var executed = false
        val job = registry.start("workspace", "build", { File(temporary, "$it.log") }, sessionId = "host") {
            executed = true
            ShellResult(0, "done", false, false, 1, ShellExecutor.MODE_ONESHOT)
        }
        registry.cancel(job.id)
        while (tasks.isNotEmpty()) tasks.removeFirst().run()

        assertEquals(false, executed)
        assertEquals(BackgroundJobState.CANCELLED, registry.find(job.id)?.state,
            "An accepted cancellation must not leave the job permanently RUNNING before its coroutine starts")
    }
}
