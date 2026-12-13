package com.mine.mio.core.memory

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.mine.mio.core.memory.db.MemoryDatabase
import com.mine.mio.core.memory.di.inMemoryMemoryDatabase
import com.mine.mio.core.memory.store.MemoryRepositoryImpl
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryScope
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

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

    @Test
    fun `Room MemoryDatabase opens Rust memory_db schema seamlessly with zero validation error`(
        @TempDir tempDir: File,
    ) = runBlocking {
        val schemaRs = File("../../core-rs/crates/mio-knowledge/src/memory_db.rs")
        assertTrue(schemaRs.isFile, "memory_db.rs not found at ${schemaRs.absolutePath}")
        val src = schemaRs.readText()
        val ddlMatch = Regex("""const MEMORY_SCHEMA_SQL: &str = r#"([\s\S]*?)"#;""").find(src)
        val rustDdl = requireNotNull(ddlMatch?.groupValues?.get(1))
        val hashMatch = Regex("""MEMORY_ROOM_IDENTITY_HASH: &str = "([0-9a-f]+)";""").find(src)
        val rustHash = requireNotNull(hashMatch?.groupValues?.get(1))

        val dbFile = File(tempDir, "rust_created_memory.db")
        val driver = BundledSQLiteDriver()
        driver.open(dbFile.absolutePath).use { conn ->
            for (stmt in rustDdl.split(';')) {
                val trimmed = stmt.trim()
                if (trimmed.isNotEmpty()) {
                    conn.prepare(trimmed).use { it.step() }
                }
            }
            conn.prepare(
                "INSERT OR REPLACE INTO room_master_table (id, identity_hash) VALUES (42, '$rustHash')",
            ).use { it.step() }
            conn.prepare("PRAGMA user_version = 1").use { it.step() }
            conn.prepare(
                "INSERT INTO memory_file (scope_type, scope_id, category, name, content, updated_at, pinned, sort_order) " +
                    "VALUES ('GLOBAL', '', 'PROFILE', 'user', '来自 Rust 记忆', 1000, 1, 0)",
            ).use { it.step() }
        }

        val db = Room.databaseBuilder<MemoryDatabase>(name = dbFile.absolutePath)
            .setDriver(driver)
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        try {
            val files = db.memoryFileDao().getByScope("GLOBAL", "")
            assertEquals(1, files.size)
            assertEquals("来自 Rust 记忆", files.single().content)
        } finally {
            db.close()
        }
    }
}
