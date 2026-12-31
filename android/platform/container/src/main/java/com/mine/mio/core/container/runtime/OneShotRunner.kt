package com.mine.mio.core.container.runtime

import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit

// shell 输出限额唯一权威：合流 128KB 截断；会话/单发两形态同额
internal object ShellLimits {
    const val OUTPUT_MAX_CHARS = 128 * 1024
}

// 单发形态原始执行结果（exit=-1 + timedOut=true = 超时强杀；输出为截得的部分输出）
data class OneShotOutcome(
    val exit: Int,
    val output: String,
    val truncated: Boolean,
    val timedOut: Boolean,
)

// 单发运行器：argv 数组式 ProcessBuilder 起进程（零 shell 拼接），stdout+stderr 合流；
// 超时强杀；输出走限额排水收集器（超限后续读丢弃到 EOF 防反压）。阻塞原语，由 ShellExecutor / 后端在 IO 内调用。
object OneShotRunner {

    private const val GRACE_JOIN_MS = 1_000L

    fun run(
        argv: List<String>,
        env: Map<String, String> = emptyMap(),
        timeoutMs: Long,
        // 原生 shell 的宿主 cwd；null = 继承进程 cwd
        workingDirectory: File? = null,
        // 进程启动前需从继承环境剥离的敏感变量（大小写不敏感匹配，兼容 Windows/POSIX）。
        unsetEnv: Set<String> = emptySet(),
        // 可选标准输入载荷（供工作区命令钩子通过 stdin 接收 JSON 上下文）；写入完成后自动关闭 stdin。
        stdin: String? = null,
    ): OneShotOutcome {
        val process = ProcessBuilder(argv)
            .redirectErrorStream(true)
            .apply {
                workingDirectory?.let { directory(it) }
                val procEnv = environment()
                if (unsetEnv.isNotEmpty()) {
                    val targets = unsetEnv.mapTo(HashSet()) { it.uppercase() }
                    procEnv.keys.removeIf { it.uppercase() in targets }
                }
                procEnv.putAll(env)
            }
            .start()
        if (stdin != null) {
            Thread {
                runCatching {
                    process.outputStream.use { out ->
                        out.write(stdin.toByteArray(Charsets.UTF_8))
                        out.flush()
                    }
                }
            }.apply {
                isDaemon = true
                start()
            }
        } else {
            runCatching { process.outputStream.close() }
        }
        val collector = CappedCollector(process.inputStream, ShellLimits.OUTPUT_MAX_CHARS)
        return try {
            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) destroyProcessTree(process)
            collector.join(GRACE_JOIN_MS)
            OneShotOutcome(
                exit = if (finished) process.exitValue() else -1,
                output = collector.text(),
                truncated = collector.truncated,
                timedOut = !finished,
            )
        } catch (e: InterruptedException) {
            // 调用方线程被中断（协程取消）：杀掉进程树防命令继续跑，再原样上抛
            destroyProcessTree(process)
            process.waitFor(GRACE_JOIN_MS, TimeUnit.MILLISECONDS)
            throw e
        }
    }

    // 尽量递归收割子进程树（JVM 9+ 单测与支持 Process.toHandle 的运行时生效；低版本 Android 静默退回 destroyForcibly）
    // ⚠ 必须经公共接口 java.lang.ProcessHandle 反射调用，不可用 handle.javaClass（包私有 ProcessHandleImpl 会抛 IllegalAccessException）
    private fun destroyProcessTree(process: Process) {
        runCatching {
            val phClass = Class.forName("java.lang.ProcessHandle")
            val handle = Process::class.java.getMethod("toHandle").invoke(process) ?: return@runCatching
            val descendants = phClass.getMethod("descendants").invoke(handle) as? java.util.stream.Stream<*>
            val destroyChild = phClass.getMethod("destroyForcibly")
            descendants?.use { stream ->
                stream.forEach { child ->
                    if (child != null) {
                        runCatching { destroyChild.invoke(child) }.getOrNull()
                    }
                }
            }
        }.getOrNull()
        process.destroyForcibly()
    }
}

// 限额排水收集器：守护线程读到 EOF；maxChars 满后只置 truncated 不再存，继续排水防管道堵死；
// 强杀时流关闭异常静默保留已读内容（异常不得逃逸线程）。
internal class CappedCollector(stream: InputStream, private val maxChars: Int) {

    private val builder = StringBuilder()

    @Volatile
    var truncated = false
        private set

    private val thread = Thread {
        try {
            stream.bufferedReader(Charsets.UTF_8).use { reader ->
                val buffer = CharArray(4096)
                while (true) {
                    val read = reader.read(buffer)
                    if (read < 0) break
                    synchronized(builder) {
                        val remaining = maxChars - builder.length
                        if (remaining > 0) builder.append(buffer, 0, minOf(read, remaining))
                        if (read > remaining) truncated = true
                    }
                }
            }
        } catch (_: Exception) {
            // 保留已读内容即可
        }
    }.apply {
        isDaemon = true
        start()
    }

    fun join(millis: Long) = thread.join(millis)

    fun text(): String = synchronized(builder) { builder.toString() }
}
