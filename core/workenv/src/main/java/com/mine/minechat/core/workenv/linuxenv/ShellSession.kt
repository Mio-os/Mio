package com.mine.minechat.core.workenv.linuxenv

import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** 会话单命令结果（polluted = 超时未达哨兵/进程死亡/IO 异常，会话不可信，处置归 Manager）。 */
internal data class SessionOutcome(
    val exit: Int,
    val output: String,
    val truncated: Boolean,
    val timedOut: Boolean,
    val polluted: Boolean,
)

/** 会话抽象（Manager 只吃接口，JVM 单测注入 Fake；真实现 = [ShellSession]）。 */
internal interface CommandSession {
    val alive: Boolean
    fun execute(command: String, timeoutMs: Long): SessionOutcome
    fun kill()
}

/**
 * 常驻 proot sh 会话（M2-D3 / §3.4）：裸 `/bin/sh` stdin/stdout 管道、stderr 合流；
 * 每命令写 `cmd` + `printf '\n__MC_<nonce>__%d\n' $?`（nonce = 每命令随机 hex，防命令输出撞帧；
 * 前置换行 = 命令输出不带尾换行时哨兵仍独立成行）→ 读线程逐行入队 → 执行线程带 deadline 扫到
 * marker 解析 exit。**污染判定**：超时 marker 未达 / 进程死亡 / stdin 写不进 → polluted=true，
 * 杀会话转单发由 [ShellSessionManager] 处置；输出同款 128KB 限额（超限只计数不存，继续扫行找 marker）。
 */
internal class ShellSession(argv: List<String>, env: Map<String, String>) : CommandSession {

    private val process = ProcessBuilder(argv)
        .redirectErrorStream(true)
        .apply { environment().putAll(env) }
        .start()
    private val stdin = process.outputStream.bufferedWriter(Charsets.UTF_8)
    // 元素类型必须是**非空**：java.util.concurrent 队列契约禁 null（offer 见 null 即 NPE）——
    // 2026-10-18 真机闪退实证（R8 栈 nc.run → 本类 reader finally 的 lines.add(null) EOF 哨兵炸读行
    // 守护线程 → 未捕获异常杀进程）。改 Any + 独立哨兵对象：真实行原样入队零包装分配，EOF = Eof 单例。
    private val lines = LinkedBlockingQueue<Any>()

    /** EOF 哨兵：独立对象身份判等，永不与真实输出行（String）碰撞。 */
    private object Eof

    @Volatile
    private var dead = false

    private val reader = Thread {
        try {
            process.inputStream.bufferedReader(Charsets.UTF_8).use { r ->
                while (true) {
                    val line = r.readLine() ?: break
                    lines.add(line)
                }
            }
        } catch (_: Exception) {
            // 杀会话时流关闭属预期
        } finally {
            dead = true
            lines.add(Eof) // EOF 哨兵，唤醒轮询方（null 禁入：见 lines 声明处注释）
        }
    }.apply {
        isDaemon = true
        start()
    }

    override val alive: Boolean get() = process.isAlive && !dead

    override fun execute(command: String, timeoutMs: Long): SessionOutcome {
        val marker = "__MC_${newNonce()}__"
        lines.clear() // 先清上一条命令的背景残响（正常路径队列为空，防串帧），再发本条
        try {
            stdin.write(command)
            stdin.newLine()
            stdin.write("printf '\\n${marker}%d\\n' \$?")
            stdin.newLine()
            stdin.flush()
        } catch (e: Exception) {
            return SessionOutcome(-1, "", false, false, polluted = true)
        }
        val out = StringBuilder()
        var truncated = false
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val remain = deadline - System.currentTimeMillis()
            if (remain <= 0) {
                return SessionOutcome(-1, out.toString(), truncated, timedOut = true, polluted = true)
            }
            when (val v = lines.poll(minOf(remain, POLL_SLICE_MS), TimeUnit.MILLISECONDS)) {
                null, Eof -> {
                    // poll 到点 或 EOF 哨兵：死亡即污染，活着就继续等
                    if (dead || !process.isAlive) {
                        return SessionOutcome(-1, out.toString(), truncated, false, polluted = true)
                    }
                }
                is String -> {
                    val exit = parseMarker(v, marker)
                    if (exit != null) {
                        return SessionOutcome(exit, out.toString(), truncated, timedOut = false, polluted = false)
                    }
                    if (out.length < ShellLimits.OUTPUT_MAX_CHARS) {
                        val room = ShellLimits.OUTPUT_MAX_CHARS - out.length
                        if (v.length + 1 <= room) {
                            out.append(v).append('\n')
                        } else {
                            out.append(v, 0, room)
                            truncated = true
                        }
                    } else {
                        truncated = true
                    }
                }
            }
        }
    }

    override fun kill() {
        try {
            stdin.close()
        } catch (_: Exception) {
        }
        process.destroyForcibly()
    }

    companion object {

        private const val POLL_SLICE_MS = 200L

        /** 每命令新 nonce（16 位随机 hex）：命令输出即使刻意 echo marker 文本也撞不上。 */
        fun newNonce(): String = UUID.randomUUID().toString().replace("-", "").take(16)

        /**
         * 哨兵帧解析（纯函数，单测钉死四态）：**整行** == prefix + 非负十进制 → exit；
         * 行中夹带 marker 文本 / nonce 不符 / 数字缺失或带负号 = null（当普通输出收进结果，不误触发）。
         */
        fun parseMarker(line: String, markerPrefix: String): Int? {
            if (!line.startsWith(markerPrefix)) return null
            return line.substring(markerPrefix.length).toIntOrNull()?.takeIf { it >= 0 }
        }
    }
}
