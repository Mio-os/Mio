package com.mine.mio.core.workenv.process

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

// ProcessSessionManager 真实子进程全链路单测：
// 覆盖同步直返、前台超时自动转后台（不杀进程）、运行中实时读、stdin 交互输入、daemon 免超时、输出上限 watchdog 与取消回收。
class ProcessSessionManagerTest {

    private val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

    private fun shellSpec(winCmd: String, unixCmd: String): ShellLaunchSpec =
        if (isWindows) {
            ShellLaunchSpec(
                argv = listOf("cmd.exe", "/d", "/s", "/c", "chcp 65001 >nul && $winCmd"),
                mode = "windows_host",
            )
        } else {
            ShellLaunchSpec(
                argv = listOf("/bin/sh", "-c", unixCmd),
                mode = "linux_host",
            )
        }

    @Test
    fun `fast foreground command completes synchronously without background notification`(@TempDir temp: File) = runBlocking {
        val mgr = ProcessSessionManager(jobsDir = File(temp, "jobs"))
        val notified = AtomicInteger(0)
        try {
            val spec = shellSpec("echo hello-sync", "echo hello-sync")
            val outcome = mgr.launch(
                envId = "e1",
                sessionId = "s1",
                workspaceBindingId = "b1",
                command = "echo hello-sync",
                cwd = temp.absolutePath,
                mode = spec.mode,
                runInBackground = false,
                isDaemon = false,
                waitMs = 10_000L,
                backgroundTimeoutMs = 60_000L,
                onBackgroundSettled = { notified.incrementAndGet() },
            ) { logFile -> ProcessLauncher.start(spec, logFile) }

            assertTrue(outcome is ProcessStartOutcome.Completed, "预期同步完成，实际=$outcome")
            val done = outcome as ProcessStartOutcome.Completed
            assertEquals(ProcessState.FINISHED, done.snapshot.state)
            assertEquals(0, done.snapshot.exit)
            assertTrue(done.summary.text.contains("hello-sync"))
            delay(150L)
            assertEquals(0, notified.get(), "同步完成不得重复触发后台通知")
        } finally {
            mgr.shutdown()
        }
    }

    @Test
    fun `foreground command exceeding waitMs auto-backgrounds without killing and streams live output`(@TempDir temp: File) = runBlocking {
        val mgr = ProcessSessionManager(jobsDir = File(temp, "jobs"))
        val notified = AtomicInteger(0)
        try {
            val spec = shellSpec(
                winCmd = "echo phase-1 & ping -n 3 127.0.0.1 >nul & echo phase-2",
                unixCmd = "echo phase-1; sleep 1.5; echo phase-2",
            )
            val outcome = mgr.launch(
                envId = "e1",
                sessionId = "s1",
                workspaceBindingId = "b1",
                command = "staged-cmd",
                cwd = temp.absolutePath,
                mode = spec.mode,
                runInBackground = false,
                isDaemon = false,
                waitMs = 350L,
                backgroundTimeoutMs = 60_000L,
                onBackgroundSettled = { notified.incrementAndGet() },
            ) { logFile -> ProcessLauncher.start(spec, logFile) }

            assertTrue(outcome is ProcessStartOutcome.Backgrounded, "预期超时自动转后台，实际=$outcome")
            val bg = outcome as ProcessStartOutcome.Backgrounded
            assertTrue(bg.promotedFromTimeout)
            assertEquals(ProcessState.RUNNING, bg.snapshot.state)

            // 运行中即可实时读到 phase-1
            val liveDeadline = System.currentTimeMillis() + 3_000L
            var sawPhase1WhileRunning = false
            while (System.currentTimeMillis() < liveDeadline) {
                val slice = mgr.readOutput(bg.snapshot.id, offsetBytes = 0L)
                if (slice != null && slice.text.contains("phase-1")) {
                    sawPhase1WhileRunning = true
                    break
                }
                delay(50L)
            }
            assertTrue(sawPhase1WhileRunning, "运行中应能实时读到第一段输出")

            // 等进程自然退出后应拿到 phase-2 且后台通知只发一次
            val finishDeadline = System.currentTimeMillis() + 10_000L
            while (mgr.find(bg.snapshot.id)?.state == ProcessState.RUNNING && System.currentTimeMillis() < finishDeadline) {
                delay(50L)
            }
            val finalSnap = mgr.find(bg.snapshot.id)
            assertNotNull(finalSnap)
            assertEquals(ProcessState.FINISHED, finalSnap!!.state)
            assertEquals(0, finalSnap.exit)
            val full = mgr.readOutput(bg.snapshot.id, offsetBytes = 0L)!!.text
            assertTrue(full.contains("phase-1") && full.contains("phase-2"), "完整日志缺失: $full")
            assertEquals(1, notified.get(), "超时晋升后台完成后必须精确触发 1 次通知")
        } finally {
            mgr.shutdown()
        }
    }

    @Test
    fun `sendInput feeds stdin to live interactive process and receives echoed response`(@TempDir temp: File) = runBlocking {
        val mgr = ProcessSessionManager(jobsDir = File(temp, "jobs"))
        try {
            val spec = if (isWindows) {
                ShellLaunchSpec(
                    argv = listOf(
                        "powershell", "-NoProfile", "-NonInteractive", "-Command",
                        "[Console]::WriteLine('READY'); \$line = [Console]::In.ReadLine(); [Console]::WriteLine('GOT:' + \$line)",
                    ),
                    mode = "windows_host",
                )
            } else {
                ShellLaunchSpec(
                    argv = listOf("/bin/sh", "-c", "echo READY; read line; echo GOT:\$line"),
                    mode = "linux_host",
                )
            }
            val outcome = mgr.launch(
                envId = "e1",
                sessionId = "s1",
                workspaceBindingId = "b1",
                command = "interactive",
                cwd = temp.absolutePath,
                mode = spec.mode,
                runInBackground = true,
                isDaemon = false,
                waitMs = 1_000L,
                backgroundTimeoutMs = 30_000L,
            ) { logFile -> ProcessLauncher.start(spec, logFile) } as ProcessStartOutcome.Backgrounded

            // 等进程吐出 READY
            val readyDeadline = System.currentTimeMillis() + 8_000L
            while (System.currentTimeMillis() < readyDeadline) {
                val out = mgr.readOutput(outcome.snapshot.id)?.text.orEmpty()
                if (out.contains("READY")) break
                delay(50L)
            }

            val sent = mgr.sendInput(outcome.snapshot.id, text = "mio-secret-42", appendNewline = true)
            assertTrue(sent is SendInputOutcome.Sent, "写入 stdin 失败: $sent")

            val doneDeadline = System.currentTimeMillis() + 8_000L
            while (mgr.find(outcome.snapshot.id)?.state == ProcessState.RUNNING && System.currentTimeMillis() < doneDeadline) {
                delay(50L)
            }
            val snap = mgr.find(outcome.snapshot.id)!!
            assertEquals(ProcessState.FINISHED, snap.state)
            assertEquals(0, snap.exit)
            val text = mgr.readOutput(snap.id)!!.text
            assertTrue(text.contains("GOT:mio-secret-42"), "未读到交互回显: $text")
        } finally {
            mgr.shutdown()
        }
    }

    @Test
    fun `daemon ignores short background timeout until explicitly stopped`(@TempDir temp: File) = runBlocking {
        val mgr = ProcessSessionManager(jobsDir = File(temp, "jobs"))
        val notified = AtomicInteger(0)
        try {
            val spec = shellSpec(
                winCmd = "echo daemon-up & ping -n 20 127.0.0.1 >nul",
                unixCmd = "echo daemon-up; sleep 20",
            )
            val bg = mgr.launch(
                envId = "e1",
                sessionId = "s1",
                workspaceBindingId = "b1",
                command = "daemon",
                cwd = temp.absolutePath,
                mode = spec.mode,
                runInBackground = true,
                isDaemon = true,
                waitMs = 1_000L,
                backgroundTimeoutMs = 200L, // daemon 应忽略该短超时
                onBackgroundSettled = { notified.incrementAndGet() },
            ) { logFile -> ProcessLauncher.start(spec, logFile) } as ProcessStartOutcome.Backgrounded

            delay(600L)
            assertEquals(ProcessState.RUNNING, mgr.find(bg.snapshot.id)?.state, "daemon 不得被短超时杀掉")
            val stopped = mgr.stop(bg.snapshot.id)
            assertNotNull(stopped)
            val stopDeadline = System.currentTimeMillis() + 3_000L
            while (mgr.find(bg.snapshot.id)?.state == ProcessState.RUNNING && System.currentTimeMillis() < stopDeadline) {
                delay(50L)
            }
            assertEquals(ProcessState.CANCELLED, mgr.find(bg.snapshot.id)?.state)
            assertEquals(0, notified.get(), "主动停止不投递完成/失败通知")
        } finally {
            mgr.shutdown()
        }
    }

    @Test
    fun `output size watchdog terminates runaway producer`(@TempDir temp: File) = runBlocking {
        val mgr = ProcessSessionManager(
            jobsDir = File(temp, "jobs"),
            maxLogBytes = 2_048L,
            watchdogIntervalMs = 150L,
        )
        try {
            val spec = if (isWindows) {
                ShellLaunchSpec(
                    argv = listOf(
                        "powershell", "-NoProfile", "-NonInteractive", "-Command",
                        "while (\$true) { [Console]::WriteLine('A' * 512); Start-Sleep -Milliseconds 30 }",
                    ),
                    mode = "windows_host",
                )
            } else {
                ShellLaunchSpec(
                    argv = listOf("/bin/sh", "-c", "while true; do printf '%0512d\\n' 0; sleep 0.03; done"),
                    mode = "linux_host",
                )
            }
            val bg = mgr.launch(
                envId = "e1",
                sessionId = "s1",
                workspaceBindingId = "b1",
                command = "flood",
                cwd = temp.absolutePath,
                mode = spec.mode,
                runInBackground = true,
                isDaemon = true,
                waitMs = 500L,
                backgroundTimeoutMs = 60_000L,
            ) { logFile -> ProcessLauncher.start(spec, logFile) } as ProcessStartOutcome.Backgrounded

            val deadline = System.currentTimeMillis() + 8_000L
            while (mgr.find(bg.snapshot.id)?.state == ProcessState.RUNNING && System.currentTimeMillis() < deadline) {
                delay(50L)
            }
            val snap = mgr.find(bg.snapshot.id)!!
            assertEquals(ProcessState.FAILED, snap.state)
            assertTrue(snap.outputLimitExceeded)
            assertEquals(137, snap.exit)
        } finally {
            mgr.shutdown()
        }
    }

    @Test
    fun `cancelling foreground wait kills process tree immediately`(@TempDir temp: File) = runBlocking {
        val mgr = ProcessSessionManager(jobsDir = File(temp, "jobs"))
        try {
            val spec = shellSpec(
                winCmd = "ping -n 20 127.0.0.1 >nul",
                unixCmd = "sleep 20",
            )
            val job = async {
                mgr.launch(
                    envId = "e1",
                    sessionId = "s1",
                    workspaceBindingId = "b1",
                    command = "long-wait",
                    cwd = temp.absolutePath,
                    mode = spec.mode,
                    runInBackground = false,
                    isDaemon = false,
                    waitMs = 15_000L,
                    backgroundTimeoutMs = 60_000L,
                ) { logFile -> ProcessLauncher.start(spec, logFile) }
            }
            delay(250L)
            job.cancel()
            var cancelled = false
            try {
                job.await()
            } catch (_: CancellationException) {
                cancelled = true
            }
            assertTrue(cancelled)
            val deadline = System.currentTimeMillis() + 3_000L
            while (mgr.listForSession("s1").any { it.state == ProcessState.RUNNING } && System.currentTimeMillis() < deadline) {
                delay(50L)
            }
            assertFalse(mgr.listForSession("s1").any { it.state == ProcessState.RUNNING })
        } finally {
            mgr.shutdown()
        }
    }
}
