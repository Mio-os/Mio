package com.mine.minechat.feature.logcat

import java.io.IOException

// 本进程 logcat 读取器：跳过历史缓冲只收新日志，[start] 阻塞式逐行读取，须跑在 IO 线程
internal class LogcatReader(private val open: () -> Process, private val onLine: (String) -> Unit) {

    private var process: Process? = null
    private var stopped = false

    fun start() {
        val proc = open()
        synchronized(this) {
            if (stopped) {
                proc.destroy()
                return
            }
            process = proc
        }
        try {
            proc.inputStream.bufferedReader().useLines { lines -> lines.forEach(onLine) }
        } catch (_: IOException) {
            // stop() 销毁进程后流被关闭，属预期退出
        } finally {
            synchronized(this) {
                process?.destroy()
                process = null
            }
        }
    }

    @Synchronized
    fun stop() {
        stopped = true
        process?.destroy()
        process = null
    }
}

internal fun openLogcatProcess(): Process = Runtime.getRuntime().exec(
    arrayOf("logcat", "-v", "time", "--pid=${android.os.Process.myPid()}", "-T", "1"),
)
