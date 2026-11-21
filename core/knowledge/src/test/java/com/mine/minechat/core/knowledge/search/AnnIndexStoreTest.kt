package com.mine.minechat.core.knowledge.search

import com.mine.minechat.core.knowledge.dao.ChunkVectorRow
import com.mine.minechat.core.knowledge.search.ann.AnnEngine
import com.mine.minechat.core.knowledge.search.ann.AnnIndex
import com.mine.minechat.core.knowledge.search.ann.AnnIndexStore
import com.mine.minechat.core.knowledge.search.ann.VectorBucket
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class AnnIndexStoreTest {
    @TempDir
    lateinit var directory: File

    private val bucket = VectorBucket("book", "embedding", 2)
    private val vector = floatArrayOf(1f, 0f)
    private val rows = listOf(
        ChunkVectorRow(1, "old-a", EmbeddingCodec.encode(vector)),
        ChunkVectorRow(2, "old-b", EmbeddingCodec.encode(vector)),
    )

    @Test
    fun `published index opens after restart and is cleared before a write`() = runBlocking {
        val firstEngine = FileAnnEngine()
        val first = AnnIndexStore(directory, { "db-a" }, firstEngine, this)
        val page: suspend (Long) -> List<ChunkVectorRow> = { after -> rows.filter { it.rowId > after } }
        assertNull(first.recall(bucket, rows.size, vector, 2, page))
        awaitIndexFile()
        assertEquals(1, firstEngine.creates)

        val nextEngine = FileAnnEngine()
        val reopened = AnnIndexStore(directory, { "db-a" }, nextEngine, this)
        assertArrayEquals(longArrayOf(2, 1), reopened.recall(bucket, rows.size, vector, 2, page))
        assertEquals(0, nextEngine.creates)
        assertEquals(1, nextEngine.opens)
        reopened.mutate(bucket.kbId) {
            assertTrue(directory.listFiles().orEmpty().isEmpty())
        }
        assertTrue(directory.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `invalidation discards a build already reading old vectors`() = runBlocking {
        val store = AnnIndexStore(directory, { "db-a" }, FileAnnEngine(), this)
        val started = CompletableDeferred<Unit>()
        val resumed = CompletableDeferred<Unit>()
        val page: suspend (Long) -> List<ChunkVectorRow> = { after ->
            if (after == Long.MIN_VALUE) {
                started.complete(Unit)
                resumed.await()
                rows
            } else {
                emptyList()
            }
        }
        withTimeout(5_000) {
            assertNull(store.recall(bucket, rows.size, vector, 2, page))
            started.await()
            store.mutate(bucket.kbId) { resumed.complete(Unit) }
        }
        assertFalse(directory.listFiles().orEmpty().any { it.extension == "ann" })
    }

    @Test
    fun `replaced database identity retires cached file and builds from new rows`() = runBlocking {
        val engine = FileAnnEngine()
        var identity = "database-a"
        val store = AnnIndexStore(directory, { identity }, engine, this)
        val page: suspend (Long) -> List<ChunkVectorRow> = { after -> rows.filter { it.rowId > after } }
        assertNull(store.recall(bucket, rows.size, vector, 2, page))
        val old = awaitIndexFile()
        identity = "database-b"
        assertNull(store.recall(bucket, rows.size, vector, 2, page))
        assertFalse(old.exists())
        assertTrue(awaitIndexFile().name.endsWith("-database-b.ann"))
    }

    private suspend fun awaitIndexFile(): File = withTimeout(5_000) {
        while (true) {
            val file = directory.listFiles().orEmpty().firstOrNull { it.extension == "ann" }
            if (file != null) return@withTimeout file
            delay(10)
        }
        error("Index was not published")
    }
}

internal class FileAnnEngine : AnnEngine {
    override val available = true
    var creates = 0
        private set
    var opens = 0
        private set

    override fun create(dimensions: Int, capacity: Int): AnnIndex {
        creates += 1
        return FileAnnIndex()
    }

    override fun open(file: File, dimensions: Int): AnnIndex {
        opens += 1
        return FileAnnIndex(file.readLines().map(String::toLong).toMutableList())
    }
}

private class FileAnnIndex(private val keys: MutableList<Long> = mutableListOf()) : AnnIndex {
    override val size: Int get() = keys.size
    override fun add(key: Long, vector: FloatArray) {
        keys.add(key)
    }
    override fun search(query: FloatArray, limit: Int): LongArray = keys.asReversed().take(limit).toLongArray()
    override fun save(file: File) = file.writeText(keys.joinToString("\n"))
    override fun close() = Unit
}
