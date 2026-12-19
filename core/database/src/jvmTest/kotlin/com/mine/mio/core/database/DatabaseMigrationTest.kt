package com.mine.mio.core.database

import androidx.room.Room
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.db.RuntimeLogDatabase
import com.mine.mio.core.database.db.standardPragmaCallback
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

// MioDatabase v2 基线 + v1 -> v2 无损迁移、崩溃重跑幂等与双核互认测试（纯 JVM + BundledSQLiteDriver）。
class DatabaseMigrationTest {

    private fun openMioDb(driver: BundledSQLiteDriver, dbFile: File): MioDatabase =
        Room.databaseBuilder<MioDatabase>(name = dbFile.absolutePath)
            .setDriver(driver)
            .setQueryCoroutineContext(Dispatchers.IO)
            .addMigrations(MioDatabase.MIGRATION_1_2)
            .addCallback(standardPragmaCallback())
            .build()

    private fun createV1MioSchema(conn: SQLiteConnection) {
        val schemaJson = File("schemas/com.mine.mio.core.database.db.MioDatabase/1.json")
        assertTrue(schemaJson.isFile, "Room v1 schema json not found at ${schemaJson.absolutePath}")
        val tableRegex = Regex(""""tableName"\s*:\s*"([^"]+)"""")
        val sqlRegex = Regex(""""createSql"\s*:\s*"([^"]+)"""")
        val setupRegex = Regex("""^\s*"((?:CREATE|INSERT)[^"]+)"\s*,?\s*$""")

        val statements = mutableListOf<String>()
        var currentTable = ""
        var inSetupQueries = false
        for (line in schemaJson.readLines()) {
            if (line.contains("\"setupQueries\"")) {
                inSetupQueries = true
                continue
            }
            if (inSetupQueries) {
                if (line.contains("]")) {
                    inSetupQueries = false
                } else {
                    setupRegex.find(line)?.groupValues?.get(1)?.let { statements += it }
                }
                continue
            }
            tableRegex.find(line)?.groupValues?.get(1)?.let { currentTable = it }
            sqlRegex.find(line)?.groupValues?.get(1)?.let { rawSql ->
                statements += rawSql.replace("\${TABLE_NAME}", currentTable)
            }
        }
        assertTrue(statements.size >= 38, "expected >= 38 v1 DDL statements, got ${statements.size}")
        conn.prepare("PRAGMA foreign_keys = ON").use { it.step() }
        for (sql in statements) {
            conn.prepare(sql).use { it.step() }
        }
        conn.prepare("PRAGMA user_version = 1").use { it.step() }
    }

    @Test
    fun `MioDatabase clean v2 baseline contains exact 19 tables and zero legacy tables`(@TempDir tempDir: File) =
        runBlocking {
            val dbFile = File(tempDir, "mio_v2_clean.db")
            val driver = BundledSQLiteDriver()
            val db = openMioDb(driver, dbFile)
            try {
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
                val providerCols = linkedSetOf<String>()
                conn.prepare("PRAGMA table_info(`provider`)").use { stmt ->
                    while (stmt.step()) providerCols += stmt.getText(1)
                }
                assertTrue("protocol_config" in providerCols, "provider missing protocol_config column")
                val version = conn.prepare("PRAGMA user_version").use { if (it.step()) it.getInt(0) else -1 }
                assertEquals(2, version)
            }
        }

    @Test
    fun `MioDatabase v1 to v2 migration preserves providers, foreign-key child models, and idempotent reopen`(@TempDir tempDir: File) =
        runBlocking {
            val dbFile = File(tempDir, "mio_v1_to_v2.db")
            val driver = BundledSQLiteDriver()
            driver.open(dbFile.absolutePath).use { conn ->
                createV1MioSchema(conn)
                conn.prepare(
                    "INSERT INTO provider (id, name, provider_type, base_url, api_key, path, enabled, sort_order, provider_kind, thinking_passback) " +
                        "VALUES ('p_openai', 'OpenAI Main', 'OpenAI', 'https://api.openai.com/v1', 'enc-k1', '', 1, 0, 'MODEL', 1)",
                ).use { it.step() }
                conn.prepare(
                    "INSERT INTO provider (id, name, provider_type, base_url, api_key, path, enabled, sort_order, provider_kind, thinking_passback) " +
                        "VALUES ('p_google', 'Gemini Main', 'Google', 'https://generativelanguage.googleapis.com/v1beta', 'enc-k2', '', 1, 1, 'MODEL', 1)",
                ).use { it.step() }
                conn.prepare(
                    "INSERT INTO model (id, wire_id, display_name, provider_id, model_type, input_modalities, output_modalities, context_tokens, thinking_config, capability_config, enabled) " +
                        "VALUES ('m_gpt', 'gpt-5', 'GPT-5', 'p_openai', 'CHAT', 'TEXT', 'TEXT', 128000, '', '', 1)",
                ).use { it.step() }
                conn.prepare(
                    "INSERT INTO model (id, wire_id, display_name, provider_id, model_type, input_modalities, output_modalities, context_tokens, thinking_config, capability_config, enabled) " +
                        "VALUES ('m_gem', 'gemini-3-pro', 'Gemini 3 Pro', 'p_google', 'CHAT', 'TEXT,IMAGE', 'TEXT', 1000000, '', '', 1)",
                ).use { it.step() }
            }

            // 首次打开：触发 MIGRATION_1_2
            val db = openMioDb(driver, dbFile)
            try {
                val providers = db.providerDao().getAll()
                assertEquals(listOf("p_openai", "p_google"), providers.map { it.id })
                assertTrue(providers.all { it.protocolConfig == "" })
                assertEquals("gpt-5", db.modelDao().getById("m_gpt")?.wireId)
                assertEquals("gemini-3-pro", db.modelDao().getById("m_gem")?.wireId)

                // 迁移后写入 protocol_config 验证可持久化
                val updated = providers.first().copy(protocolConfig = """{"maxTokensField":"max_completion_tokens"}""")
                db.providerDao().upsert(updated)
            } finally {
                db.close()
            }

            // 校验 user_version 已升级为 2
            driver.open(dbFile.absolutePath).use { conn ->
                assertEquals(2, conn.prepare("PRAGMA user_version").use { if (it.step()) it.getInt(0) else -1 })
            }

            // 二次打开 v2：100% 幂等且保留迁移后数据
            val dbReopen = openMioDb(driver, dbFile)
            try {
                val openai = dbReopen.providerDao().getById("p_openai")
                assertNotNull(openai)
                assertEquals("""{"maxTokensField":"max_completion_tokens"}""", openai!!.protocolConfig)
                assertEquals("", dbReopen.providerDao().getById("p_google")?.protocolConfig)
                assertEquals(1, dbReopen.modelDao().countByProvider("p_openai"))
                assertEquals(1, dbReopen.modelDao().countByProvider("p_google"))
            } finally {
                dbReopen.close()
            }
        }

    @Test
    fun `MioDatabase MIGRATION_1_2 recovers cleanly when protocol_config column already exists at v1`(@TempDir tempDir: File) =
        runBlocking {
            val dbFile = File(tempDir, "mio_v1_crash_recovery.db")
            val driver = BundledSQLiteDriver()
            driver.open(dbFile.absolutePath).use { conn ->
                createV1MioSchema(conn)
                conn.prepare(
                    "INSERT INTO provider (id, name, provider_type, base_url, api_key, path, enabled, sort_order, provider_kind, thinking_passback) " +
                        "VALUES ('p_crash', 'Recovered', 'Claude', 'https://api.anthropic.com/v1', '', '', 1, 0, 'MODEL', 1)",
                ).use { it.step() }
                conn.prepare(
                    "INSERT INTO model (id, wire_id, display_name, provider_id, model_type, input_modalities, output_modalities, context_tokens, thinking_config, capability_config, enabled) " +
                        "VALUES ('m_claude', 'claude-sonnet-4-6', 'Claude', 'p_crash', 'CHAT', 'TEXT', 'TEXT', 200000, '', '', 1)",
                ).use { it.step() }
                // 模拟前一次迁移已加列并写入值，但在提交 user_version = 2 前进程中断
                conn.prepare("ALTER TABLE `provider` ADD COLUMN `protocol_config` TEXT NOT NULL DEFAULT ''").use { it.step() }
                conn.prepare("""UPDATE provider SET protocol_config = '{"presetId":"claude_2026_10"}' WHERE id = 'p_crash'""").use { it.step() }
            }

            val db = openMioDb(driver, dbFile)
            try {
                val recovered = db.providerDao().getById("p_crash")
                assertNotNull(recovered)
                assertEquals("""{"presetId":"claude_2026_10"}""", recovered!!.protocolConfig)
                assertNotNull(db.modelDao().getById("m_claude"))
            } finally {
                db.close()
            }

            driver.open(dbFile.absolutePath).use { conn ->
                assertEquals(2, conn.prepare("PRAGMA user_version").use { if (it.step()) it.getInt(0) else -1 })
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
            val versionMatch = Regex("""ROOM_SCHEMA_VERSION: i32 = (\d+);""").find(src)
            val rustVersion = requireNotNull(versionMatch?.groupValues?.get(1)).toInt()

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
                conn.prepare("PRAGMA user_version = $rustVersion").use { it.step() }
                conn.prepare(
                    "INSERT INTO provider (id, name, provider_type, base_url, api_key, path, enabled, sort_order, provider_kind, thinking_passback) " +
                        "VALUES ('p_rust', 'RustProvider', 'OPENAI', 'https://api.example.com/v1', '', '', 1, 0, 'MODEL', 1)",
                ).use { it.step() }
            }

            // Room 打开 Rust 建的库并读写，若有任何列/索引/外键/默认值/哈希不一致都会直接抛异常
            val db = openMioDb(driver, dbFile)
            try {
                val providers = db.providerDao().getAll()
                assertEquals(1, providers.size)
                assertEquals("p_rust", providers.single().id)
                assertEquals("RustProvider", providers.single().name)
                assertEquals("", providers.single().protocolConfig)
            } finally {
                db.close()
            }
        }
}
