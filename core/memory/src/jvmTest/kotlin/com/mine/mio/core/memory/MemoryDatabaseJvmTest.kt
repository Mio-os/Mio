package com.mine.mio.core.memory

import com.mine.mio.core.memory.di.inMemoryMemoryDatabase
import com.mine.mio.core.memory.store.MemoryRepositoryImpl
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryScope
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class MemoryDatabaseJvmTest {

    @Test
    fun `real Windows SQLite memory database supports write, read, and delete`() = runBlocking {
        val db = inMemoryMemoryDatabase()
        try {
            val repo = MemoryRepositoryImpl(db.memoryFileDao(), db.memoryChangeDao())
            val scope = MemoryScope.global()
            repo.writeFile(scope, MemoryCategory.COMPREHENSIVE, "user_pref", "喜欢纯 JVM", ifVersion = null)

            val read = repo.getFile(scope, MemoryCategory.COMPREHENSIVE, "user_pref")
            assertNotNull(read)
            assertEquals("喜欢纯 JVM", read!!.content)

            repo.deleteFile(scope, MemoryCategory.COMPREHENSIVE, "user_pref", ifVersion = read.version)
            assertNull(repo.getFile(scope, MemoryCategory.COMPREHENSIVE, "user_pref"))
        } finally {
            db.close()
        }
    }
}
