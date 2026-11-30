package com.mine.mio.core.tools.util

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import okhttp3.Call
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import com.mine.mio.core.domain.coroutines.runSuspendCatching

// 可取消的阻塞 HTTP（工具层共用）：OkHttp 不理线程中断，取消唯一手段 = call.cancel() 掐 socket；
// 取消监听一直保留到正文 EOF/close；响应仍由调用方 use 关闭，收到响应头不代表消费结束。
suspend fun Call.executeCancellable(): Response {
    val job = currentCoroutineContext().job
    val cancelSignal = Job(job)
    cancelSignal.invokeOnCompletion { cause ->
        if (cause != null) runSuspendCatching { cancel() }
    }
    return try {
        val response = execute()
        if (!job.isActive) {
            runSuspendCatching { response.close() }
            job.ensureActive()
        }
        val body = response.body
        val source = object : ForwardingSource(body.source()) {
            override fun read(sink: Buffer, byteCount: Long): Long = try {
                job.ensureActive()
                super.read(sink, byteCount).also { if (it == -1L) cancelSignal.complete() }
            } catch (e: IOException) {
                cancelSignal.complete()
                if (!job.isActive) throw CancellationException("HTTP body cancelled", e)
                throw e
            }

            override fun close() {
                try { super.close() } finally { cancelSignal.complete() }
            }
        }.buffer()
        response.newBuilder().body(object : ResponseBody() {
            override fun contentType() = body.contentType()
            override fun contentLength() = body.contentLength()
            override fun source() = source
        }).build()
    } catch (e: IOException) {
        cancelSignal.complete()
        if (!job.isActive) throw CancellationException("HTTP call cancelled", e)
        throw e
    } catch (e: Throwable) {
        cancelSignal.complete()
        throw e
    }
}
