package com.mine.minechat.feature.netcapture

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mine.minechat.core.network.debug.NetworkDebugInterceptor
import com.mine.minechat.core.network.debug.NetworkLogStore
import com.mine.minechat.feature.netcapture.component.chunkCount
import com.mine.minechat.feature.netcapture.component.textChunk
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.BufferedSink
import okio.buffer
import okio.sink
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

// 非 UI 真机压力验证，末端拦截器接收实际序列化字节。
@RunWith(AndroidJUnit4::class)
class LargeRequestBodyTest {
    @Test fun fullCaptureLazyReadAndExport() = runBlocking {
        val directory = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "large-request-test")
        val store = NetworkLogStore(directory)
        val wire = MessageDigest.getInstance("SHA-256")
        val client = OkHttpClient.Builder()
            .addInterceptor(NetworkDebugInterceptor(store))
            .addInterceptor { chain ->
                val request = chain.request()
                DigestOutputStream(DiscardOutput, wire).sink().buffer().use { request.body!!.writeTo(it) }
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body("".toResponseBody()).build()
            }.build()
        val body = LargeBody()
        val scope = CoroutineScope(Job() + Dispatchers.Main)
        val gate = CountDownLatch(1)
        try {
            client.newCall(Request.Builder().url("https://example.invalid/").post(body).build()).execute().close()
            val entry = store.entries.value.single()
            assertEquals(body.expectedBytes, entry.requestBodyBytes)
            val opened = AtomicInteger()
            val workerStarted = CountDownLatch(1)
            val session = RequestBodySession(entry.id, scope) {
                assertNotSame(Looper.getMainLooper(), Looper.myLooper())
                opened.incrementAndGet()
                workerStarted.countDown()
                check(gate.await(10, TimeUnit.SECONDS))
                store.openRequestBody(it)
            }
            withContext(Dispatchers.Main) {
                session.select(0, entry.requestBodyBytes)
                session.select(1, entry.requestBodyBytes)
                assertEquals(0, opened.get())
                session.select(RequestBodyTab, entry.requestBodyBytes)
                assertSame(RequestBodyState.Loading, session.state.value)
            }
            assertTrue(workerStarted.await(10, TimeUnit.SECONDS))
            withContext(Dispatchers.Main) {
                session.select(1, entry.requestBodyBytes)
                session.select(RequestBodyTab, entry.requestBodyBytes)
                assertSame(RequestBodyState.Loading, session.state.value)
            }
            val pulse = withContext(Dispatchers.Main) { MainThreadPulse().apply { run() } }
            val start = SystemClock.elapsedRealtime()
            gate.countDown()
            val tree = try {
                withTimeout(30_000) { session.state.first { it is RequestBodyState.Tree } } as RequestBodyState.Tree
            } finally {
                withContext(Dispatchers.Main) { pulse.stop() }
            }
            val elapsed = SystemClock.elapsedRealtime() - start
            assertEquals(513, tree.document.rows[1].children)
            assertEquals(517, tree.visible.size)
            val field = tree.document.rows[tree.visible[514]].value
            assertEquals(body.fill + 1, field.length)
            assertTrue(textChunk(field, chunkCount(field) - 1).endsWith("尾"))
            withContext(Dispatchers.Main) {
                session.select(1, entry.requestBodyBytes)
                session.select(RequestBodyTab, entry.requestBodyBytes)
                assertSame(tree, session.state.value)
            }
            assertEquals(1, opened.get())
            val exported = MessageDigest.getInstance("SHA-256")
            DigestOutputStream(DiscardOutput, exported).use(session::exportTo)
            assertArrayEquals(wire.digest(), exported.digest())
            Log.i("LargeRequestBodyTest", "chars=8000000 items=513 bytes=${entry.requestBodyBytes} " +
                "parseMs=$elapsed maxMainIntervalMs=${pulse.longest} heapGrowthBytes=${pulse.peakGrowth}")
            Unit
        } finally {
            gate.countDown()
            scope.cancel()
            store.clear()
        }
    }

    private class MainThreadPulse : Runnable {
        private val handler = Handler(Looper.getMainLooper())
        private val runtime = Runtime.getRuntime()
        private val initialHeap = runtime.totalMemory() - runtime.freeMemory()
        private var previous = SystemClock.uptimeMillis()
        var longest = 0L
        var peakGrowth = 0L

        override fun run() {
            val now = SystemClock.uptimeMillis()
            longest = maxOf(longest, now - previous)
            previous = now
            peakGrowth = maxOf(peakGrowth, runtime.totalMemory() - runtime.freeMemory() - initialHeap)
            handler.postDelayed(this, 8L)
        }

        fun stop() {
            run()
            handler.removeCallbacks(this)
        }
    }

    private class LargeBody : RequestBody() {
        val prefix = (0 until 512).joinToString(",", "{\"messages\":[", ",\"") { "\"$it\"" }
        val suffix = "尾\"]}"
        val fill = 8_000_000 - prefix.length - suffix.length
        val expectedBytes = prefix.length + fill.toLong() * 3 + suffix.toByteArray().size
        override fun contentType() = "application/json".toMediaType()
        override fun contentLength() = expectedBytes
        override fun writeTo(sink: BufferedSink) {
            sink.writeUtf8(prefix)
            val block = "汉".repeat(4096).toByteArray()
            repeat(fill / 4096) { sink.write(block) }
            sink.write(block, 0, fill % 4096 * 3)
            sink.writeUtf8(suffix)
        }
    }

    private object DiscardOutput : OutputStream() {
        override fun write(b: Int) = Unit
        override fun write(b: ByteArray, off: Int, len: Int) = Unit
    }
}
