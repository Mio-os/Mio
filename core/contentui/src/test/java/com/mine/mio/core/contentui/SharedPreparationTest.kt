package com.mine.mio.core.contentui

import com.mine.mio.core.model.cache.WeightedLruCache
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger

class SharedPreparationTest {
    @Test fun concurrentReadersShareWorkAndOneCancellationDoesNotCancelTheResult() = runBlocking {
        val cache = WeightedLruCache<String, String>(4, 100) { _, value -> value.length.toLong() }
        val shared = SharedPreparation(cache)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        val first = async { shared.get("same") { calls.incrementAndGet(); entered.complete(Unit); release.await(); "ready" } }
        entered.await()
        val readers = List(20) { async { shared.get("same") { calls.incrementAndGet(); "wrong" } } }
        first.cancel()
        release.complete(Unit)
        readers.forEach { assertEquals("ready", it.await()) }
        assertEquals(1, calls.get())
        assertEquals("ready", shared.get("same") { error("warm result must not prepare again") })
    }
}
