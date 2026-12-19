package com.mine.mio.core.mobile

import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

// Shizuku UserService 执行体（M3 ADB 通道）：本类由 Shizuku 以 shell uid 加载运行，
// Runtime.exec 执行单条命令（官方 newProcess 已私有化，UserService 是指定替代）。
// ⚠ 类名被 R8 混淆后 ComponentName 反射加载即断链——keep 规则见 consumer-rules.pro。
class MobileShellService : IMobileShellService.Stub() {

    override fun exec(command: String, timeoutMs: Int): String = execInDir(command, "", timeoutMs)

    override fun execInDir(command: String, cwd: String?, timeoutMs: Int): String {
        return runCatching {
            val builder = ProcessBuilder("sh", "-c", command)
            val dirPath = cwd?.trim().orEmpty()
            if (dirPath.isNotEmpty()) {
                val dir = java.io.File(dirPath)
                if (!dir.isDirectory) {
                    return "exit=$FAILED_EXIT\n工作目录不存在：$dirPath"
                }
                builder.directory(dir)
            }
            val process = builder.start()
            var stdout = ""
            var stderr = ""
            val readers = listOf(
                thread { stdout = readAll(process.inputStream) },
                thread { stderr = readAll(process.errorStream) },
            )
            val exited = runCatching {
                process.waitFor(timeoutMs.coerceAtLeast(1_000).toLong(), TimeUnit.MILLISECONDS)
            }.getOrDefault(false)
            if (!exited) process.destroyForcibly()
            readers.forEach { reader -> runCatching { reader.join(JOIN_CAP_MS) } }
            buildString {
                append("exit=")
                if (exited) {
                    append(runCatching { process.exitValue() }.getOrDefault(FAILED_EXIT))
                } else {
                    append(FAILED_EXIT)
                    append("\n[超时 已强杀]")
                }
                append('\n')
                append(stdout.take(CAP))
                if (stderr.isNotBlank()) append("\n[stderr] ").append(stderr.take(CAP))
            }
        }.getOrElse { "exit=$FAILED_EXIT\n执行失败：${it.message}" }
    }

    override fun destroy() {
        // Shizuku 解绑回调：终止本进程（kotlin.concurrent.thread 默认 start=true，严禁二次 .start() 抛 IllegalThreadStateException）
        thread(name = "mobile-shell-exit") { Runtime.getRuntime().exit(0) }
    }

    private fun readAll(stream: InputStream): String = runCatching {
        readBoundedAndDrain(stream, MAX_CAPTURE_BYTES)
    }.getOrDefault("")

    companion object {
        private const val FAILED_EXIT = -999
        private const val CAP = 30_000
        private const val MAX_CAPTURE_BYTES = 256 * 1024
        private const val JOIN_CAP_MS = 2_000L

        internal fun readBoundedAndDrain(stream: InputStream, maxBytes: Int = MAX_CAPTURE_BYTES): String {
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var captured = 0
            stream.use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read < 0) break
                    val remain = maxBytes - captured
                    if (remain > 0) {
                        val take = minOf(read, remain)
                        out.write(buf, 0, take)
                        captured += take
                    }
                }
            }
            return out.toString(Charsets.UTF_8.name())
        }
    }
}
