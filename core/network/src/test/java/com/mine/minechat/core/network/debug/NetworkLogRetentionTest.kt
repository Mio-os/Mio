package com.mine.minechat.core.network.debug

import com.mine.minechat.core.model.NetworkLogEntry
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class NetworkLogRetentionTest {
    @TempDir lateinit var cache: File

    private fun entry(id: Int, bytes: Long = 0) =
        NetworkLogEntry(id.toString(), 0, "POST", "https://example.com", requestBodyBytes = bytes)

    @Test fun countAndDiskBudgetKeepNewestWhole() {
        assertEquals((0 until 50).map { entry(it) }, trimNetworkLogs((0 until 60).map { entry(it) }))
        val half = MaxRequestCacheBytes / 2
        assertEquals(2, trimNetworkLogs((0 until 6).map { entry(it, half) }).size)
        val big = entry(0, MaxRequestCacheBytes + 1)
        assertEquals(listOf(big), trimNetworkLogs(listOf(big, entry(1))))
    }

    @Test fun evictionAndClearReleaseFiles() {
        val store = NetworkLogStore(cache)
        repeat(51) { id ->
            val bytes = store.capture(id.toString()) { it.writeText("body $id") }
            store.append(entry(id, bytes))
        }
        assertEquals(50, cache.listFiles()!!.size)
        assertFalse(cache.resolve("0.body").exists())
        store.openRequestBody("50").bufferedReader().use { assertEquals("body 50", it.readText()) }
        store.clear()
        assertTrue(cache.listFiles()!!.isEmpty())
    }

    @Test fun responseGrowthEnforcesMemoryBudget() {
        val store = NetworkLogStore(cache)
        val response = "x".repeat(NetworkLogEntry.RESPONSE_BODY_MAX_CHARS)
        repeat(17) { store.append(entry(it).copy(requestBodyBytes = null)) }
        for (id in 16 downTo 0) store.update(id.toString()) { it.copy(responseBody = response) }
        assertTrue(store.entries.value.sumOf { it.responseBody?.length ?: 0 } <= MaxResponseChars)
        assertEquals("16", store.entries.value.first().id)
    }
}
