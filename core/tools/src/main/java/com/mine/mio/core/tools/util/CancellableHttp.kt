package com.mine.mio.core.tools.util

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import okhttp3.Call
import okhttp3.Response

// 可取消的阻塞 HTTP（工具层共用）：OkHttp 不理线程中断，取消唯一手段 = call.cancel() 掐 socket；
// 子 Job 在父协程进入 Cancelling 时立即触发 cancel()，正常收到响应头后 complete() 释放监听，避免把待读正文连接掐断。
suspend fun Call.executeCancellable(): Response {
    val job = currentCoroutineContext().job
    val cancelSignal = Job(job)
    cancelSignal.invokeOnCompletion { cause ->
        if (cause != null) runCatching { cancel() }
    }
    return try {
        val response = execute()
        if (!job.isActive) {
            runCatching { response.close() }
            job.ensureActive()
        }
        response
    } catch (e: IOException) {
        if (!job.isActive) throw CancellationException("HTTP call cancelled", e)
        throw e
    } finally {
        cancelSignal.complete()
    }
}
