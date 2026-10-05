package com.mine.minechat.feature.logcat

import java.io.IOException

/**
 * 本进程 logcat 读取器：`logcat -v time --pid=<本进程> -T 1`（跳过历史缓冲，只收开始之后的新日志，无需 root）。
 * [start] 阻塞式逐行读取直到进程被 [stop] 销毁或自然退出，须跑在 IO 线程。
 */
internal class LogcatReader(private val onLine: (String) -> Unit) {

    private var process: Process? = null

    fun start() {
        val proc = Runtime.getRuntime().exec(
            arrayOf("logcat", "-v", "time", "--pid=${android.os.Process.myPid()}", "-T", "1"),
        )
        process = proc
        try {
            proc.inputStream.bufferedReader().useLines { lines -> lines.forEach(onLine) }
        } catch (_: IOException) {
            // stop() 销毁进程后流被关闭，属预期退出路径
        }
    }

    fun stop() {
        process?.destroy()
        process = null
    }
}
