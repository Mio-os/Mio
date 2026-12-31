package com.mine.mio.core.container.runtime

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.Optional

class OneShotRunnerTest {

    @TempDir
    lateinit var tempDir: File

    private fun findProcessHandle(pid: Long): Any? {
        val phClass = Class.forName("java.lang.ProcessHandle")
        val opt = phClass.getMethod("of", Long::class.javaPrimitiveType).invoke(null, pid) as Optional<*>
        return opt.orElse(null)
    }

    private fun isPidAlive(pid: Long): Boolean {
        val handle = findProcessHandle(pid) ?: return false
        val phClass = Class.forName("java.lang.ProcessHandle")
        return phClass.getMethod("isAlive").invoke(handle) as Boolean
    }

    private fun forceKillPid(pid: Long) {
        runCatching {
            val handle = findProcessHandle(pid) ?: return
            val phClass = Class.forName("java.lang.ProcessHandle")
            phClass.getMethod("destroyForcibly").invoke(handle)
        }
    }

    @Test
    fun `超时强杀必须经公共 ProcessHandle 接口递归收割孙进程而非留孤儿`() {
        val pidFile = File(tempDir, "grandchild.pid")
        val isWindows = System.getProperty("os.name")?.lowercase().orEmpty().contains("win")
        val argv = if (isWindows) {
            val script = "\$p = Start-Process -FilePath 'ping.exe' -ArgumentList '-n','60','127.0.0.1' -WindowStyle Hidden -PassThru; " +
                "Set-Content -Path '${pidFile.absolutePath.replace("'", "''")}' -Value \$p.Id; " +
                "Start-Sleep -Seconds 60"
            listOf("powershell.exe", "-NoProfile", "-Command", script)
        } else {
            val script = "sleep 60 & echo \$! > '${pidFile.absolutePath.replace("'", "'\\''")}'; wait"
            listOf("sh", "-c", script)
        }

        var grandchildPid: Long? = null
        try {
            val outcome = OneShotRunner.run(argv = argv, timeoutMs = 2_500L)
            assertTrue(outcome.timedOut, "预期超时强杀")
            assertTrue(outcome.exit == -1, "超时退出码应为 -1，实际=${outcome.exit}")
            assertTrue(pidFile.isFile, "父进程应在超时前拉起孙进程并写出 PID 文件")
            grandchildPid = pidFile.readText().trim().toLong()

            // 给 OS 短暂回收窗口（最多 2s 轮询状态，不盲 sleep）
            val deadline = System.currentTimeMillis() + 2_000L
            while (System.currentTimeMillis() < deadline && isPidAlive(grandchildPid)) {
                Thread.sleep(50)
            }
            assertFalse(
                isPidAlive(grandchildPid),
                "超时强杀后孙进程 (pid=$grandchildPid) 仍存活——destroyProcessTree 未能沿公共 ProcessHandle 接口收割进程树",
            )
        } finally {
            grandchildPid?.let(::forceKillPid)
        }
    }
}
