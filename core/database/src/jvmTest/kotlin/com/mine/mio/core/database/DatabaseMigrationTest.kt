package com.mine.mio.core.database

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.mine.mio.core.database.db.MIO_MIGRATION_1_2
import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.db.RUNTIME_MIGRATION_1_2
import com.mine.mio.core.database.db.RuntimeLogDatabase
import com.mine.mio.core.database.db.standardPragmaCallback
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

// Beta 1 (v1) -> v2 正式迁移验证：确保移除 flow_graph / flow_execution / flow_event 时其余所有用户表数据 100% 完好无损。
class DatabaseMigrationTest {

    @Test
    fun `MioDatabase v1 to v2 drops flow and preserves all other tables`(@TempDir tempDir: File) = runBlocking {
        val dbFile = File(tempDir, "mio_v1.db")
        val driver = BundledSQLiteDriver()
        // 1. 构造 v1 库并插入 flow + provider 数据
        val v1SchemaSql = readSchemaCreateSql("com.mine.mio.core.database.db.MioDatabase/1.json")
        driver.open(dbFile.absolutePath).use { conn ->
            v1SchemaSql.forEach { conn.execSQL(it) }
            conn.execSQL("INSERT INTO flow(id, payload, created_at, updated_at) VALUES('f1', '{}', 1, 1)")
            conn.execSQL(
                "INSERT INTO provider(id, name, provider_type, base_url, api_key, path, enabled, sort_order, provider_kind, thinking_passback) " +
                    "VALUES('p1', 'OpenAI', 'OpenAI', 'https://api.openai.com/v1', 'k', '/chat/completions', 1, 0, 'MODEL', 1)",
            )
            conn.execSQL("PRAGMA user_version = 1")
        }

        // 2. 用 v2 MioDatabase + MIO_MIGRATION_1_2 打开并校验
        val db = Room.databaseBuilder<MioDatabase>(name = dbFile.absolutePath)
            .setDriver(driver)
            .setQueryCoroutineContext(Dispatchers.IO)
            .addMigrations(MIO_MIGRATION_1_2)
            .addCallback(standardPragmaCallback())
            .build()
        try {
            val p1 = db.providerDao().getById("p1")
            assertNotNull(p1, "provider 数据必须在 v1->v2 迁移后完好保留")
            assertEquals("OpenAI", p1?.name)
        } finally {
            db.close()
        }

        // 3. 确认 flow 表已彻底清理且 user_version = 2
        driver.open(dbFile.absolutePath).use { conn ->
            val hasFlow = conn.prepare("SELECT name FROM sqlite_master WHERE type='table' AND name='flow'").use { it.step() }
            assertFalse(hasFlow, "flow 表应已被迁移删除")
            val version = conn.prepare("PRAGMA user_version").use { if (it.step()) it.getInt(0) else -1 }
            assertEquals(2, version)
        }
    }

    @Test
    fun `RuntimeLogDatabase v1 to v2 drops flow_event and flow_execution and preserves automation_runs`(@TempDir tempDir: File) = runBlocking {
        val dbFile = File(tempDir, "runtime_v1.db")
        val driver = BundledSQLiteDriver()
        val v1SchemaSql = readSchemaCreateSql("com.mine.mio.core.database.db.RuntimeLogDatabase/1.json")
        driver.open(dbFile.absolutePath).use { conn ->
            v1SchemaSql.forEach { conn.execSQL(it) }
            conn.execSQL("INSERT INTO flow_execution(id, session_id, started_at, payload) VALUES('r1', 's1', 100, '{}')")
            conn.execSQL("INSERT INTO flow_event(run_id, type, payload, timestamp) VALUES('r1', 'start', '{}', 100)")
            conn.execSQL(
                "INSERT INTO automation_runs(task_id, session_id, trigger_key, logical_target, input_ids, started_at, finished_at, status, duration_ms) " +
                    "VALUES('t1', 's1', 'k1', 's1', '[]', 100, 200, 'SUCCESS', 100)",
            )
            conn.execSQL("PRAGMA user_version = 1")
        }

        val db = Room.databaseBuilder<RuntimeLogDatabase>(name = dbFile.absolutePath)
            .setDriver(driver)
            .setQueryCoroutineContext(Dispatchers.IO)
            .addMigrations(RUNTIME_MIGRATION_1_2)
            .addCallback(standardPragmaCallback())
            .build()
        try {
            val row = db.automationRuns().claimed("t1", "k1", "s1")
            assertNotNull(row, "automation_runs 数据必须在 v1->v2 迁移后完好保留")
            assertEquals("t1", row?.taskId)
        } finally {
            db.close()
        }

        driver.open(dbFile.absolutePath).use { conn ->
            val hasFlowExec = conn.prepare("SELECT name FROM sqlite_master WHERE type='table' AND name='flow_execution'").use { it.step() }
            val hasFlowEvent = conn.prepare("SELECT name FROM sqlite_master WHERE type='table' AND name='flow_event'").use { it.step() }
            assertFalse(hasFlowExec, "flow_execution 表应已被迁移删除")
            assertFalse(hasFlowEvent, "flow_event 表应已被迁移删除")
            val version = conn.prepare("PRAGMA user_version").use { if (it.step()) it.getInt(0) else -1 }
            assertEquals(2, version)
        }
    }

    private fun readSchemaCreateSql(relativeSchemaPath: String): List<String> {
        val candidates = listOf(
            File("schemas/$relativeSchemaPath"),
            File("core/database/schemas/$relativeSchemaPath"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("未找到 Room schema 文件：$relativeSchemaPath (cwd=${File(".").absolutePath})")
        val text = file.readText()
        val sql = mutableListOf<String>()
        val entitySplit = text.split("\"tableName\": \"")
        for (i in 1 until entitySplit.size) {
            val block = entitySplit[i]
            val tableName = block.substringBefore('"')
            Regex("\"createSql\": \"((?:\\\\.|[^\"\\\\])*)\"").findAll(block).forEach { m ->
                val raw = m.groupValues[1]
                    .replace("\\\"", "\"")
                    .replace("\\\\", "\\")
                    .replace("\${TABLE_NAME}", tableName)
                sql += raw
            }
        }
        val setupIdx = text.indexOf("\"setupQueries\": [")
        if (setupIdx >= 0) {
            val setupBlock = text.substring(setupIdx).substringBefore(']')
            Regex("\"((?:\\\\.|[^\"\\\\])*)\"").findAll(setupBlock.substringAfter('[')).forEach { m ->
                sql += m.groupValues[1].replace("\\\"", "\"").replace("\\\\", "\\")
            }
        }
        return sql
    }
}
