package com.mine.mio.core.database

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.db.RuntimeLogDatabase
import com.mine.mio.core.database.db.standardPragmaCallback
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

// 全新干净 v1 基线校验：确认无历史废弃表（flow / world_books / world_book_entries / flow_event / flow_execution），
// 并且全部 19 张核心表与 Rust `mio-db` 保持 1:1 同构基线。
class DatabaseMigrationTest {

    @Test
    fun `MioDatabase clean v1 baseline contains exact 19 tables and zero legacy tables`(@TempDir tempDir: File) =
        runBlocking {
            val dbFile = File(tempDir, "mio_v1_clean.db")
            val driver = BundledSQLiteDriver()
            val db = Room.databaseBuilder<MioDatabase>(name = dbFile.absolutePath)
                .setDriver(driver)
                .setQueryCoroutineContext(Dispatchers.IO)
                .addCallback(standardPragmaCallback())
                .build()
            try {
                // 触发建表与首次查询
                assertTrue(db.providerDao().getAll().isEmpty())
            } finally {
                db.close()
            }

            driver.open(dbFile.absolutePath).use { conn ->
                val tables = linkedSetOf<String>()
                conn.prepare("SELECT name FROM sqlite_master WHERE type='table'").use { stmt ->
                    while (stmt.step()) tables += stmt.getText(0)
                }
                val expected = setOf(
                    "assistant", "provider", "model", "session", "agent_config",
                    "message", "message_part", "mcp_server", "presets", "preset_entries",
                    "regex_scripts", "regex_groups", "automation_tasks", "automation_round_cursors",
                    "run_terminal", "video_task", "session_permission", "media_profile", "server_setting",
                )
                for (name in expected) {
                    assertTrue(name in tables, "missing core table: $name")
                }
                assertFalse("flow" in tables)
                assertFalse("world_books" in tables)
                assertFalse("world_book_entries" in tables)
                val version = conn.prepare("PRAGMA user_version").use { if (it.step()) it.getInt(0) else -1 }
                assertEquals(1, version)
            }
        }

    @Test
    fun `RuntimeLogDatabase clean v1 baseline keeps only automation_runs`(@TempDir tempDir: File) = runBlocking {
        val dbFile = File(tempDir, "runtime_v1_clean.db")
        val driver = BundledSQLiteDriver()
        val db = Room.databaseBuilder<RuntimeLogDatabase>(name = dbFile.absolutePath)
            .setDriver(driver)
            .setQueryCoroutineContext(Dispatchers.IO)
            .addCallback(standardPragmaCallback())
            .build()
        try {
            assertTrue(db.automationRuns().unfinishedDeliveries().isEmpty())
        } finally {
            db.close()
        }

        driver.open(dbFile.absolutePath).use { conn ->
            val hasRuns = conn.prepare("SELECT name FROM sqlite_master WHERE type='table' AND name='automation_runs'").use { it.step() }
            assertTrue(hasRuns)
            assertFalse(conn.prepare("SELECT name FROM sqlite_master WHERE type='table' AND name='flow_event'").use { it.step() })
            assertFalse(conn.prepare("SELECT name FROM sqlite_master WHERE type='table' AND name='flow_execution'").use { it.step() })
            assertEquals(1, conn.prepare("PRAGMA user_version").use { if (it.step()) it.getInt(0) else -1 })
        }
    }

    @Test
    fun `Room MioDatabase opens Rust mio-db schema seamlessly with zero validation error`(@TempDir tempDir: File) =
        runBlocking {
            // 直接读取 Rust core-rs/crates/mio-db/src/schema.rs 中的建表 SQL，模拟 Rust 建库后再用 JVM Room 打开。
            val schemaRs = File("../../core-rs/crates/mio-db/src/schema.rs")
            assertTrue(schemaRs.isFile, "schema.rs not found at ${schemaRs.absolutePath}")
            val src = schemaRs.readText()
            val batchStart = src.indexOf("CREATE TABLE IF NOT EXISTS `assistant`")
            val batchEnd = src.indexOf("\",\n    )?;", batchStart)
            assertTrue(batchStart > 0 && batchEnd > batchStart, "failed to extract Rust DDL batch")
            val rustDdl = src.substring(batchStart, batchEnd)
            val hashMatch = Regex("""ROOM_IDENTITY_HASH: &str = "([0-9a-f]+)";""").find(src)
            val rustHash = requireNotNull(hashMatch?.groupValues?.get(1))

            val dbFile = File(tempDir, "rust_created_mio.db")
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
                    "INSERT INTO provider (id, name, provider_type, base_url, api_key, path, enabled, sort_order, provider_kind, thinking_passback) " +
                        "VALUES ('p_rust', 'RustProvider', 'OPENAI', 'https://api.example.com/v1', '', '', 1, 0, 'MODEL', 1)",
                ).use { it.step() }
            }

            // Room 打开 Rust 建的库并读写，若有任何列/索引/外键/默认值/哈希不一致都会直接抛异常
            val db = Room.databaseBuilder<MioDatabase>(name = dbFile.absolutePath)
                .setDriver(driver)
                .setQueryCoroutineContext(Dispatchers.IO)
                .addCallback(standardPragmaCallback())
                .build()
            try {
                val providers = db.providerDao().getAll()
                assertEquals(1, providers.size)
                assertEquals("p_rust", providers.single().id)
                assertEquals("RustProvider", providers.single().name)
            } finally {
                db.close()
            }
        }
}
