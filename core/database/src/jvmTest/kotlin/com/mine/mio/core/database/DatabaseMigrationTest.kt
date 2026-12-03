package com.mine.mio.core.database

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.mine.mio.core.database.db.MIO_MIGRATION_1_2
import com.mine.mio.core.database.db.MIO_MIGRATION_2_3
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

        // 2. 用 v3 MioDatabase + MIO_MIGRATION_1_2 + MIO_MIGRATION_2_3 打开并校验全链升级
        val db = Room.databaseBuilder<MioDatabase>(name = dbFile.absolutePath)
            .setDriver(driver)
            .setQueryCoroutineContext(Dispatchers.IO)
            .addMigrations(MIO_MIGRATION_1_2, MIO_MIGRATION_2_3)
            .addCallback(standardPragmaCallback())
            .build()
        try {
            val p1 = db.providerDao().getById("p1")
            assertNotNull(p1, "provider 数据必须在 v1->v3 迁移后完好保留")
            assertEquals("OpenAI", p1?.name)
        } finally {
            db.close()
        }

        // 3. 确认 flow / world_books / world_book_entries 已彻底清理且 user_version = 3
        driver.open(dbFile.absolutePath).use { conn ->
            val hasFlow = conn.prepare("SELECT name FROM sqlite_master WHERE type='table' AND name='flow'").use { it.step() }
            assertFalse(hasFlow, "flow 表应已被迁移删除")
            val hasWb = conn.prepare("SELECT name FROM sqlite_master WHERE type='table' AND name='world_books'").use { it.step() }
            assertFalse(hasWb, "world_books 表应已被迁移删除")
            val hasWbEntry = conn.prepare("SELECT name FROM sqlite_master WHERE type='table' AND name='world_book_entries'").use { it.step() }
            assertFalse(hasWbEntry, "world_book_entries 表应已被迁移删除")
            val version = conn.prepare("PRAGMA user_version").use { if (it.step()) it.getInt(0) else -1 }
            assertEquals(3, version)
        }
    }

    @Test
    fun `MioDatabase v2 to v3 drops worldbooks and cleans regex_scripts while keeping display scripts`(@TempDir tempDir: File) = runBlocking {
        val dbFile = File(tempDir, "mio_v2.db")
        val driver = BundledSQLiteDriver()
        val v2SchemaSql = readSchemaCreateSql("com.mine.mio.core.database.db.MioDatabase/2.json")
        driver.open(dbFile.absolutePath).use { conn ->
            v2SchemaSql.forEach { conn.execSQL(it) }
            conn.execSQL("INSERT INTO presets(id, name, squash_system_messages, created_at, updated_at) VALUES('pr1', 'P', 0, 1, 1)")
            conn.execSQL("INSERT INTO world_books(id, name, owner_assistant_id, enabled, created_at, updated_at) VALUES('wb1', '书', NULL, 1, 1, 1)")
            conn.execSQL("INSERT INTO world_book_entries(world_book_id, entry_id, title, keys_json, keysecondary_json, content, enabled, constant, selective, selective_logic, position, depth, role, sort_order, probability, use_probability, case_sensitive, match_whole_words) VALUES('wb1', 'e1', 't', '[]', '[]', 'c', 1, 0, 0, 0, 1, 4, 0, 0, 100, 0, 0, 0)")
            conn.execSQL("INSERT INTO regex_groups(id, name, owner_assistant_id, created_at, updated_at) VALUES('g1', '显示组', NULL, 1, 1)")
            // 1. 纯显示正则 -> 必须保留
            conn.execSQL("INSERT INTO regex_scripts(id, name, group_id, sort_order, find_regex, replace_string, trim_strings_json, placement_json, disabled, markdown_only, prompt_only, substitute_regex, run_on_edit, min_depth, max_depth, created_at, preset_id, updated_at) VALUES('s_display', '显示脚本', 'g1', 0, 'foo', 'bar', '[]', '[2]', 0, 1, 0, 0, 1, NULL, NULL, 1, NULL, 1)")
            // 2. 纯 promptOnly 正则 -> 应被清理
            conn.execSQL("INSERT INTO regex_scripts(id, name, group_id, sort_order, find_regex, replace_string, trim_strings_json, placement_json, disabled, markdown_only, prompt_only, substitute_regex, run_on_edit, min_depth, max_depth, created_at, preset_id, updated_at) VALUES('s_prompt', '发包脚本', 'g1', 1, 'a', 'b', '[]', '[2]', 0, 0, 1, 0, 1, NULL, NULL, 1, NULL, 1)")
            // 3. 预设内置正则 -> 应被清理
            conn.execSQL("INSERT INTO regex_scripts(id, name, group_id, sort_order, find_regex, replace_string, trim_strings_json, placement_json, disabled, markdown_only, prompt_only, substitute_regex, run_on_edit, min_depth, max_depth, created_at, preset_id, updated_at) VALUES('s_preset', '预设脚本', NULL, 0, 'x', 'y', '[]', '[2]', 0, 1, 0, 0, 1, NULL, NULL, 1, 'pr1', 1)")
            conn.execSQL("PRAGMA user_version = 2")
        }

        val db = Room.databaseBuilder<MioDatabase>(name = dbFile.absolutePath)
            .setDriver(driver)
            .setQueryCoroutineContext(Dispatchers.IO)
            .addMigrations(MIO_MIGRATION_1_2, MIO_MIGRATION_2_3)
            .addCallback(standardPragmaCallback())
            .build()
        try {
            assertNotNull(db.presetDao().getById("pr1"))
            val kept = db.regexScriptDao().getById("s_display")
            assertNotNull(kept, "显示正则必须在 v2->v3 后完好保留")
            assertEquals("foo", kept?.findRegex)
            assertEquals(null, db.regexScriptDao().getById("s_prompt"))
            assertEquals(null, db.regexScriptDao().getById("s_preset"))
        } finally {
            db.close()
        }

        driver.open(dbFile.absolutePath).use { conn ->
            assertFalse(conn.prepare("SELECT name FROM sqlite_master WHERE type='table' AND name='world_books'").use { it.step() })
            assertFalse(conn.prepare("SELECT name FROM sqlite_master WHERE type='table' AND name='world_book_entries'").use { it.step() })
            assertEquals(3, conn.prepare("PRAGMA user_version").use { if (it.step()) it.getInt(0) else -1 })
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
