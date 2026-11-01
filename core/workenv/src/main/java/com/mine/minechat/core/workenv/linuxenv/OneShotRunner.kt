package com.mine.minechat.core.workenv.linuxenv

import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit

/** shell 输出限额唯一权威（M2-D11：合流 128KB 截断；会话/单发两形态同额）。 */
internal object ShellLimits {
    const val OUTPUT_MAX_CHARS = 128 * 1024
}

/** 单发形态原始执行结果（exit=-1 + timedOut=true = 超时强杀；输出为截得的部分输出）。 */
internal data class OneShotOutcome(
    val exit: Int,
    val output: String,
    val truncated: Boolean,
    val timedOut: Boolean,
)

/**
 * 单发运行器（M2方案 §3.4）：argv 数组式 ProcessBuilder 起 proot（零 shell 拼接），
 * stdout+stderr **合流**（redirectErrorStream）；超时 destroyForcibly；
 * 输出 = 限额排水收集器（超限后**续读丢弃到 EOF**——否则管道写满反压子进程，永远等不到退出，MR 细节）。
 * 阻塞原语：由 [ShellExecutor] 在 Dispatchers.IO 内调用；线程中断 = 杀进程后原样重抛。
 */
internal object OneShotRunner {

    private const val GRACE_JOIN_MS = 1_000L

    fun run(
        argv: List<String>,
        env: Map<String, String>,
        timeoutMs: Long,
        /** M6 原生 shell 的宿主 cwd；null = 继承进程 cwd。 */
        workingDirectory: File? = null,
    ): OneShotOutcome {
        val process = ProcessBuilder(argv)
            .redirectErrorStream(true)
            .apply {
                workingDirectory?.let { directory(it) }
                environment().putAll(env)
            }
            .start()
        val collector = CappedCollector(process.inputStream, ShellLimits.OUTPUT_MAX_CHARS)
        return try {
            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) process.destroyForcibly()
            collector.join(GRACE_JOIN_MS)
            OneShotOutcome(
                exit = if (finished) process.exitValue() else -1,
                output = collector.text(),
                truncated = collector.truncated,
                timedOut = !finished,
            )
        } catch (e: InterruptedException) {
            // 调用方线程被中断（协程取消）：杀掉进程防命令继续跑，再原样上抛
            process.destroyForcibly()
            throw e
        }
    }
}

/**
 * 限额排水收集器：专属守护线程读到 EOF；[maxChars] 满后只置 truncated 不再存，**继续排水**防管道堵死。
 * 进程被强杀时流关闭抛 IOException 族 = 静默保留已读内容（异常不得逃逸线程，防崩）。
 */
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
