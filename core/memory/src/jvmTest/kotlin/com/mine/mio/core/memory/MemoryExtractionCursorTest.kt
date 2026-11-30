package com.mine.mio.core.memory

import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.memory.di.inMemoryMemoryDatabase
import com.mine.mio.core.memory.entity.MemoryProgressEntity
import com.mine.mio.core.memory.store.MemoryRepositoryImpl
import com.mine.mio.core.memory.tool.MemoryToolRuns
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class MemoryExtractionCursorTest {

    @Test
    fun `提取游标可读写与清空且过期清扫不误删活跃游标`() = runBlocking {
        val db = inMemoryMemoryDatabase()
        try {
            val repo = MemoryRepositoryImpl(db.memoryFileDao(), db.memoryChangeDao())
            val runs = MemoryToolRuns(unused(), db, repo, unused())

            assertNull(runs.getCursor("s1"))
            runs.setCursor("s1", "r1", timestamp = 100L)
            assertEquals("r1", runs.getCursor("s1"))

            runs.setCursor("s1", "r2", timestamp = 200L)
            assertEquals("r2", runs.getCursor("s1"))

            // 插入一条历史旧回执后按高 cutoff 清扫：旧回执被清，活跃游标完好
            db.memoryRunDao().insertReceipt(MemoryProgressEntity("AUTOMATION_RUN", "old-run", "old-run", 50L))
            runs.sweepExpired(cutoff = 1_000L)
            assertEquals("r2", runs.getCursor("s1"))

            runs.clearCursor("s1")
            assertNull(runs.getCursor("s1"))
        } finally {
            db.close()
        }
    }

    private inline fun <reified T> unused(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, m, _ -> error(m.name) } as T
}
