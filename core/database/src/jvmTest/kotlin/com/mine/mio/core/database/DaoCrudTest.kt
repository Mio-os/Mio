package com.mine.mio.core.database

import androidx.room.useReaderConnection
import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.di.inMemoryMioDatabase
import com.mine.mio.core.database.di.inMemoryRuntimeLogDatabase
import com.mine.mio.core.database.entity.AgentConfigEntity
import com.mine.mio.core.database.entity.AssistantEntity
import com.mine.mio.core.database.entity.AutomationRoundCursorEntity
import com.mine.mio.core.database.entity.AutomationRunEntity
import com.mine.mio.core.database.entity.AutomationTaskEntity
import com.mine.mio.core.database.entity.McpServerEntity
import com.mine.mio.core.database.entity.MediaProfileEntity
import com.mine.mio.core.database.entity.ModelEntity
import com.mine.mio.core.database.entity.PresetEntity
import com.mine.mio.core.database.entity.PresetEntryEntity
import com.mine.mio.core.database.entity.ProviderEntity
import com.mine.mio.core.database.entity.RegexGroupEntity
import com.mine.mio.core.database.entity.RegexScriptEntity
import com.mine.mio.core.database.entity.ServerSettingEntity
import com.mine.mio.core.database.entity.SessionEntity
import com.mine.mio.core.database.entity.SessionPermissionEntity
import com.mine.mio.core.database.entity.WorldBookEntity
import com.mine.mio.core.database.entity.WorldBookEntryEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// 四件套/连接配置/引用表真库测试（纯 JVM + BundledSQLiteDriver，零 Robolectric），伴侣文件 DaoBehaviorTest。
class DaoCrudTest {

    private lateinit var db: MioDatabase

    @BeforeEach
    fun setUp() {
        db = inMemoryMioDatabase()
    }

    @AfterEach
    fun tearDown() {
        db.close()
    }

    private fun assistant(id: String, sort: Int = 0) = AssistantEntity(
        id = id, name = id, avatar = "", sortOrder = sort,
    )

    private fun provider(id: String, sort: Int = 0) = ProviderEntity(
        id = id, name = id, type = "OpenAI", sortOrder = sort,
    )

    private fun model(id: String, providerId: String, display: String, wire: String = "") = ModelEntity(
        id = id, wireId = wire, displayName = display, providerId = providerId,
    )

    @Test
    fun `provider 排序 max 与删除`() = runBlocking {
        db.providerDao().upsert(provider("p2", sort = 2))
        db.providerDao().upsert(provider("p1", sort = 1))

        assertEquals(listOf("p1", "p2"), db.providerDao().getAll().map { it.id })
        assertEquals(2, db.providerDao().maxSortOrder())

        db.providerDao().updateSortOrder("p1", 5)
        assertEquals(5, db.providerDao().maxSortOrder())

        db.providerDao().deleteById("p1")
        assertEquals(listOf("p2"), db.providerDao().getAll().map { it.id })
    }

    @Test
    fun `model 按 provider 查按 wire 反查与计数`() = runBlocking {
        db.providerDao().upsert(provider("p1"))
        db.modelDao().upsert(model("mB", "p1", display = "A", wire = "wire-b"))
        val mA = model("mA", "p1", display = "B", wire = "wire-a")
        db.modelDao().upsert(mA.copy(maxOutputTokens = 4096))
        assertEquals(4096, db.modelDao().getById("mA")?.maxOutputTokens)
        db.modelDao().upsert(mA)
        assertNull(db.modelDao().getById("mA")?.maxOutputTokens)

        assertEquals(listOf("mB", "mA"), db.modelDao().getByProvider("p1").map { it.id })
        assertEquals("mB", db.modelDao().findIdByWire("p1", "wire-b"))
        assertEquals(2, db.modelDao().countByProvider("p1"))

        db.modelDao().deleteById("mA")
        assertEquals(1, db.modelDao().countByProvider("p1"))
    }

    @Test
    fun `assistant 按 sort_order 排序与删除`() = runBlocking {
        db.assistantDao().upsert(assistant("a1", sort = 1))
        db.assistantDao().upsert(assistant("a2", sort = 0))

        assertEquals(listOf("a2", "a1"), db.assistantDao().getAll().map { it.id })
        db.assistantDao().delete(db.assistantDao().getById("a1")!!)
        assertEquals(listOf("a2"), db.assistantDao().getAll().map { it.id })
    }

    @Test
    fun `preset 整包替换清掉旧条目`() = runBlocking {
        db.presetDao().upsert(PresetEntity(id = "p1", name = "预设"))
        db.presetDao().replacePreset(
            PresetEntity(id = "p1", name = "预设"),
            listOf(
                PresetEntryEntity(presetId = "p1", entryIndex = 1, identifier = "e2"),
                PresetEntryEntity(presetId = "p1", entryIndex = 0, identifier = "e1"),
            ),
        )
        assertEquals(listOf("e1", "e2"), db.presetDao().getEntries("p1").map { it.identifier })

        db.presetDao().replacePreset(
            PresetEntity(id = "p1", name = "预设"),
            listOf(PresetEntryEntity(presetId = "p1", entryIndex = 0, identifier = "e3")),
        )
        assertEquals(listOf("e3"), db.presetDao().getEntries("p1").map { it.identifier })
    }

    @Test
    fun `worldbook 整包替换清掉旧条目`() = runBlocking {
        db.worldBookDao().replaceWorldBook(
            WorldBookEntity(id = "w1", name = "书"),
            listOf(
                WorldBookEntryEntity(worldBookId = "w1", entryId = "e1", content = "a"),
                WorldBookEntryEntity(worldBookId = "w1", entryId = "e2", content = "b"),
            ),
        )
        assertEquals(2, db.worldBookDao().getEntries("w1").size)

        db.worldBookDao().replaceWorldBook(
            WorldBookEntity(id = "w1", name = "书"),
            listOf(WorldBookEntryEntity(worldBookId = "w1", entryId = "e3", content = "c")),
        )
        assertEquals(listOf("e3"), db.worldBookDao().getEntries("w1").map { it.entryId })
    }

    @Test
    fun `regex 按组计数与按组删脚本`() = runBlocking {
        db.regexGroupDao().upsert(RegexGroupEntity(id = "g1", name = "组"))
        db.regexScriptDao().upsert(
            RegexScriptEntity(id = "s1", name = "s1", findRegex = "a", groupId = "g1"),
        )
        db.regexScriptDao().upsert(
            RegexScriptEntity(id = "s2", name = "s2", findRegex = "b", groupId = "g1"),
        )

        assertEquals(2, db.regexGroupDao().countScripts("g1"))
        db.regexGroupDao().deleteById("g1")
        assertEquals(0, db.regexGroupDao().countScripts("g1"))
        assertNull(db.regexScriptDao().getById("s1"))
    }

    @Test
    fun schemaHasOnlyTheExpectedBusinessTables() = runBlocking {
        val expected = setOf(
            "provider", "model", "assistant", "session", "agent_config", "message", "message_part", "mcp_server",
            "presets", "preset_entries", "world_books", "world_book_entries", "regex_scripts", "regex_groups",
            "flow", "automation_tasks", "automation_round_cursors", "run_terminal",
            "video_task", "session_permission", "media_profile", "server_setting",
        )
        val tables = db.useReaderConnection { conn ->
            conn.usePrepared("SELECT name FROM sqlite_master WHERE type = 'table'") { stmt ->
                buildSet { while (stmt.step()) add(stmt.getText(0)) }
            }
        } - setOf("android_metadata", "room_master_table", "sqlite_sequence")
        assertEquals(expected, tables)

        val agentColumns = db.useReaderConnection { conn ->
            conn.usePrepared("PRAGMA table_info(agent_config)") { stmt ->
                buildSet { while (stmt.step()) add(stmt.getText(1)) }
            }
        }
        assertEquals(setOf("scope", "owner_id", "overrides_json", "baseline_json", "baseline_source_json", "updated_at"), agentColumns)
    }

    @Test
    fun regexGroupsPreserveGroupOrderAndPrivateBoundaries() = runBlocking {
        db.assistantDao().upsert(assistant("a1"))
        db.regexGroupDao().upsert(RegexGroupEntity("shared", "共享"))
        db.regexGroupDao().upsert(RegexGroupEntity("private", "私有", "a1"))
        runCatching { db.regexGroupDao().upsert(RegexGroupEntity("another-private", "重复", "a1")) }
        assertNull(db.regexGroupDao().getById("another-private"))
        db.regexScriptDao().upsert(RegexScriptEntity("two", "二", "shared", 2, findRegex = "2"))
        db.regexScriptDao().upsert(RegexScriptEntity("one", "一", "shared", 1, findRegex = "1"))
        db.presetDao().upsert(PresetEntity("preset", "预设", squashSystemMessages = true))
        db.regexScriptDao().upsert(RegexScriptEntity("owned", "内置", null, findRegex = "x", presetId = "preset"))
        assertEquals(listOf("owned"), db.regexScriptDao().getByPreset("preset").map { it.id })
        assertEquals(true, db.presetDao().getById("preset")?.squashSystemMessages)
        db.regexScriptDao().upsert(RegexScriptEntity("secret", "私有", "private", 0, findRegex = "secret"))
        assertEquals(listOf("one", "two"), db.regexScriptDao().getByGroups(listOf("shared", "private"), "other").map { it.id })
        assertEquals(listOf("secret", "one", "two"), db.regexScriptDao().getByGroups(listOf("shared", "private"), "a1").map { it.id })
        db.presetDao().deleteById("preset")
        assertNull(db.regexScriptDao().getById("owned"))
        assertNotNull(db.regexScriptDao().getById("secret"))
        assertNotNull(db.regexScriptDao().getById("one"))
        db.assistantDao().delete(assistant("a1"))
        assertNull(db.regexGroupDao().getById("private"))
        assertNull(db.regexScriptDao().getById("secret"))
    }

    @Test
    fun `agent_config 按 scope 读写删`() = runBlocking {
        db.agentConfigDao().upsert(
            AgentConfigEntity(scope = "SESSION", ownerId = "s1"),
        )
        db.agentConfigDao().upsert(
            AgentConfigEntity(scope = "SESSION", ownerId = "s2"),
        )

        assertNotNull(db.agentConfigDao().get("SESSION", "s1"))
        assertEquals(2, db.agentConfigDao().listByScope("SESSION").size)

        db.agentConfigDao().delete("SESSION", "s1")
        assertNull(db.agentConfigDao().get("SESSION", "s1"))
        assertEquals(1, db.agentConfigDao().listByScope("SESSION").size)
    }

    @Test
    fun cursorIsScopedToItsTaskAndSession() = runBlocking {
        db.assistantDao().upsert(assistant("a1"))
        db.sessionDao().upsert(SessionEntity("s1", "a1", "会话"))
        db.automationTaskDao().upsert(
            AutomationTaskEntity(
                id = "t1", title = "任务", kind = "USER", enabled = true, triggersJson = "{}",
                anchorType = "GLOBAL", anchorId = "", execution = "CHILD", recurring = true,
                maxRuns = null, createdAt = 10, updatedAt = 10, nextFireAt = null, lastRunAt = null,
                runCount = 0, consecutiveMisses = 0,
            ),
        )
        val cursorDao = db.automationRoundCursorDao()
        cursorDao.upsert(AutomationRoundCursorEntity("t1", "s1", 15))
        cursorDao.upsert(AutomationRoundCursorEntity("t1", "s1", 20))
        assertEquals(20L, cursorDao.lastClaimed("t1", "s1"))
        db.sessionDao().deleteById("s1")
        assertNull(cursorDao.lastClaimed("t1", "s1"))
    }

    @Test
    fun `mcp_server 增删查`() = runBlocking {
        db.mcpServerDao().upsert(
            McpServerEntity(id = "m1", name = "server", transport = "SSE"),
        )
        assertEquals("server", db.mcpServerDao().getById("m1")?.name)
        assertEquals(1, db.mcpServerDao().observeAll().first().size)

        db.mcpServerDao().delete(db.mcpServerDao().getById("m1")!!)
        assertNull(db.mcpServerDao().getById("m1"))
    }

    @Test
    fun `session_permission 随会话级联删除且 media_profile 与 server_setting 读写正常`() = runBlocking {
        db.assistantDao().upsert(assistant("a1"))
        db.sessionDao().upsert(SessionEntity("s1", "a1", "会话"))
        db.sessionPermissionDao().upsert(SessionPermissionEntity("s1", SessionPermissionEntity.MODE_FULL, "g1", 100L))
        assertEquals(1, db.sessionPermissionDao().observeAll().first().size)
        db.sessionDao().deleteById("s1")
        assertEquals(0, db.sessionPermissionDao().observeAll().first().size)

        db.mediaProfileDao().upsert(MediaProfileEntity("img-1", MediaProfileEntity.KIND_IMAGE, """{"name":"a"}""", 10L))
        db.mediaProfileDao().upsert(MediaProfileEntity("vid-1", MediaProfileEntity.KIND_VIDEO, """{"name":"b"}""", 20L))
        assertEquals(listOf("img-1"), db.mediaProfileDao().observeByKind(MediaProfileEntity.KIND_IMAGE).first().map { it.id })
        assertEquals(listOf("vid-1"), db.mediaProfileDao().observeByKind(MediaProfileEntity.KIND_VIDEO).first().map { it.id })

        db.serverSettingDao().upsert(ServerSettingEntity("tool_description", "web_search", "desc", 30L))
        assertEquals("desc", db.serverSettingDao().getValue("tool_description", "web_search"))
        db.serverSettingDao().delete("tool_description", "web_search")
        assertNull(db.serverSettingDao().getValue("tool_description", "web_search"))
    }

    @Test
    fun `runtime_db 隔离自动化运行日志并按单任务上限裁剪且主库启用标准 PRAGMA`() = runBlocking {
        val busyTimeout = db.useReaderConnection { conn ->
            conn.usePrepared("PRAGMA busy_timeout") { stmt -> if (stmt.step()) stmt.getInt(0) else 0 }
        }
        assertEquals(5000, busyTimeout)

        val runtimeDb = inMemoryRuntimeLogDatabase()
        try {
            val runs = runtimeDb.automationRuns()
            for (i in 1..5) {
                runs.insert(
                    AutomationRunEntity(
                        taskId = "t1", sessionId = "s1", triggerKey = "k$i", logicalTarget = "s1",
                        startedAt = i * 1000L, finishedAt = i * 1000L + 50, status = "COMPLETED",
                        error = null, durationMs = 50, usagePromptTokens = null, usageCompletionTokens = null,
                    ),
                )
            }
            // 重复 trigger_key 走 IGNORE 不抛异常
            val dup = runs.insert(
                AutomationRunEntity(
                    taskId = "t1", sessionId = "s1", triggerKey = "k1", logicalTarget = "s1",
                    startedAt = 9999L, finishedAt = null, status = "RUNNING",
                    error = null, durationMs = 0, usagePromptTokens = null, usageCompletionTokens = null,
                ),
            )
            assertEquals(-1L, dup)

            runs.trimPerTask(keepPerTask = 2)
            assertNull(runs.claimed("t1", "k1", "s1"))
            assertNull(runs.claimed("t1", "k3", "s1"))
            assertNotNull(runs.claimed("t1", "k4", "s1"))
            assertNotNull(runs.claimed("t1", "k5", "s1"))

            // flow_execution @Upsert 不触发 CASCADE 误删事件；删父行自动级联删 flow_event
            val flows = runtimeDb.executions()
            flows.put(com.mine.mio.core.database.db.FlowExecutionEntity("run-1", "s1", 100L, "{}"))
            flows.event(com.mine.mio.core.database.db.FlowExecutionEventEntity(runId = "run-1", type = "run/start", payload = "{}", timestamp = 100L))
            flows.put(com.mine.mio.core.database.db.FlowExecutionEntity("run-1", "s1", 100L, """{"done":true}"""))
            flows.event(com.mine.mio.core.database.db.FlowExecutionEventEntity(runId = "run-1", type = "run/done", payload = "{}", timestamp = 200L))
            assertEquals(2, flows.events("run-1").size)
            flows.delete("run-1")
            assertEquals(0, flows.events("run-1").size)
        } finally {
            runtimeDb.close()
        }

        // usage_node_meta.active_days 仅在日期严格递增时 +1，回拨旧日期不重复累加
        val usageDb = com.mine.mio.core.database.di.inMemoryUsageDatabase()
        try {
            val ledger = usageDb.usageLedgerDao()
            ledger.touchActivity(1000L, "2026-12-02", sessionIncrement = 1L)
            ledger.touchActivity(2000L, "2026-12-02", sessionIncrement = 1L)
            ledger.touchActivity(500L, "2026-12-01", sessionIncrement = 0L)
            val meta = ledger.getMeta()!!
            assertEquals(1, meta.activeDays)
            assertEquals("2026-12-02", meta.lastActiveDay)
            assertEquals(500L, meta.firstUsedAt)
            assertEquals(2L, meta.totalSessionsCreated)
            ledger.touchActivity(3000L, "2026-12-03", sessionIncrement = 0L)
            assertEquals(2, ledger.getMeta()!!.activeDays)
        } finally {
            usageDb.close()
        }
    }
}
