package com.mine.mio.feature.logcat

import android.net.Uri
import android.os.Looper
import java.io.File
import java.io.IOException
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LogcatRecorderTest {
    private class Feed(lines: List<String>) : Process() {
        val exhausted = CountDownLatch(1)
        val closed = CountDownLatch(1)
        private val source = object : ByteArrayInputStream(lines.joinToString("\n", postfix = "\n").toByteArray()) {
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                val n = super.read(buffer, offset, length)
                if (n >= 0) return n
                exhausted.countDown()
                check(closed.await(10, TimeUnit.SECONDS))
                return -1
            }
        }
        override fun getInputStream() = source
        override fun getOutputStream() = ByteArrayOutputStream()
        override fun getErrorStream() = ByteArrayInputStream(byteArrayOf())
        override fun destroy() = closed.countDown()
        override fun waitFor(): Int { closed.await(); return 0 }
        override fun exitValue(): Int = if (closed.count == 0L) 0 else throw IllegalThreadStateException()
    }

    @Test fun stopRetainsCompleteCountAndNewestVisibleLinesAcrossBatches() = runBlocking {
        val firstLines = (1..4603).map { if (it % 17 == 0) "$it-" + "x".repeat(690) else "log $it" }
        val first = Feed(firstLines)
        val second = Feed(listOf("new run"))
        val feeds = listOf(first, second).iterator()
        val recorder = LogcatRecorder(RuntimeEnvironment.getApplication()) { feeds.next() }
        try {
            recorder.start()
            assertTrue(first.exhausted.await(5, TimeUnit.SECONDS))
            recorder.stop()
            val exported = File.createTempFile("export-log", ".txt", RuntimeEnvironment.getApplication().cacheDir)
            val result = CompletableDeferred<Boolean>()
            var callbackLooper: Looper? = null
            recorder.exportTo(Uri.fromFile(exported)) {
                callbackLooper = Looper.myLooper()
                result.complete(it)
            }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (!result.isCompleted && System.nanoTime() < deadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
            assertTrue(result.isCompleted && result.await())
            assertSame(Looper.getMainLooper(), callbackLooper)
            val diskLines = exported.readLines()
            assertTrue(diskLines.size >= 3000)
            assertEquals(firstLines.takeLast(diskLines.size), diskLines)
            val settled = withTimeout(3_000) { recorder.uiState.first { it.lineCount == firstLines.size.toLong() } }
            assertEquals(LogcatPhase.Stopped, settled.phase)
            assertEquals(firstLines.takeLast(3000).map { it.take(500) }, settled.lines)
            recorder.start()
            assertTrue(second.exhausted.await(5, TimeUnit.SECONDS))
            recorder.stop()
            val restarted = withTimeout(3_000) { recorder.uiState.first { it.lines.isNotEmpty() } }
            assertEquals(listOf("new run"), restarted.lines)
            assertEquals(1L, restarted.lineCount)
        } finally {
            first.destroy()
            second.destroy()
            recorder.stop()
        }
    }

    @Test fun unavailableReaderSettlesAndTheNextCaptureCanStart() = runBlocking {
        val next = Feed(listOf("recovered"))
        var opens = 0
        val recorder = LogcatRecorder(RuntimeEnvironment.getApplication()) {
            if (++opens == 1) throw IOException("unavailable") else next
        }
        try {
            recorder.start()
            withTimeout(3_000) { recorder.uiState.first { it.phase == LogcatPhase.Stopped } }
            recorder.start()
            assertTrue(next.exhausted.await(3, TimeUnit.SECONDS))
            recorder.stop()
            val final = withTimeout(3_000) { recorder.uiState.first { it.lines == listOf("recovered") } }
            assertEquals(LogcatPhase.Stopped, final.phase)
        } finally {
            next.destroy()
            recorder.stop()
        }
    }

    @Test fun stopWhileProcessIsOpeningClosesItBeforeReading() {
        val opening = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        val feed = Feed(listOf("unused"))
        val seen = mutableListOf<String>()
        val reader = LogcatReader({
            opening.countDown()
            check(proceed.await(5, TimeUnit.SECONDS))
            feed
        }, seen::add)
        val worker = thread { reader.start() }
        try {
            assertTrue(opening.await(5, TimeUnit.SECONDS))
            reader.stop()
            proceed.countDown()
            assertTrue(feed.closed.await(2, TimeUnit.SECONDS))
            worker.join(2000)
            assertFalse(worker.isAlive)
            assertTrue(seen.isEmpty())
        } finally {
            proceed.countDown()
            feed.destroy()
            worker.join(2000)
        }
    }

    @Test fun pendingQueueBoundsCapacityAndDropsOldestUnderBurst() {
        val recorder = LogcatRecorder(RuntimeEnvironment.getApplication()) { Feed(emptyList()) }
        val total = MaxPendingLines + 500
        for (i in 1..total) {
            recorder.enqueuePendingLine("burst-$i")
        }
        assertEquals(MaxPendingLines, recorder.pendingCount)
        val snapshot = recorder.pendingSnapshot()
        assertEquals("burst-501", snapshot.first())
        assertEquals("burst-$total", snapshot.last())
    }
}
