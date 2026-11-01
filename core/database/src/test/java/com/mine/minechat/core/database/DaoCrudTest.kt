package com.mine.minechat.core.database

import androidx.room.Room
import com.mine.minechat.core.database.db.MineChatDatabase
import com.mine.minechat.core.database.entity.AssistantEntity
import com.mine.minechat.core.database.entity.ConfigSnapshotEntity
import com.mine.minechat.core.database.entity.McpServerEntity
import com.mine.minechat.core.database.entity.ModelEntity
import com.mine.minechat.core.database.entity.PresetEntity
import com.mine.minechat.core.database.entity.PresetEntryEntity
import com.mine.minechat.core.database.entity.ProviderEntity
import com.mine.minechat.core.database.entity.RegexGroupEntity
import com.mine.minechat.core.database.entity.RegexScriptEntity
import com.mine.minechat.core.database.entity.WorldBookEntity
import com.mine.minechat.core.database.entity.WorldBookEntryEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 四件套 / 连接配置 / 引用表真库测试（P1-4 之二）：Robolectric + `Room.inMemoryDatabaseBuilder`。
 *
 * 覆盖整包替换语义（preset/worldbook 的「先删后插」在同一事务里）、引用表保序、按 scope 查配置。
 * 伴侣文件：`DaoBehaviorTest`（session/message/message_part）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DaoCrudTest {

    private lateinit var db: MineChatDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            MineChatDatabase::class.java,
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun assistant(id: String, sort: Int = 0) = AssistantEntity(
        id = id, name = id, avatar = "", systemPrompt = "", modelId = null, sortOrder = sort,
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
        db.modelDao().upsert(model("mA", "p1", display = "B", wire = "wire-a"))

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
        db.regexScriptDao().deleteByGroupId("g1")
        assertEquals(0, db.regexGroupDao().countScripts("g1"))
    }

    @Test
    fun `assistant 世界书引用替换保序`() = runBlocking {
        db.assistantDao().upsert(assistant("a1"))
        db.worldBookDao().upsert(WorldBookEntity(id = "w1", name = "一"))
        db.worldBookDao().upsert(WorldBookEntity(id = "w2", name = "二"))

        db.assistantRefDao().replaceWorldBookRefs("a1", listOf("w2", "w1"))
        assertEquals(listOf("w2", "w1"), db.assistantRefDao().getWorldBookIds("a1"))

        db.assistantRefDao().replaceWorldBookRefs("a1", listOf("w1"))
        assertEquals(listOf("w1"), db.assistantRefDao().getWorldBookIds("a1"))
    }

    @Test
    fun `config_snapshot 按 scope 读写删`() = runBlocking {
        db.configSnapshotDao().upsert(
            ConfigSnapshotEntity(id = "c1", scope = "SESSION", ownerId = "s1", payload = "{}"),
        )
        db.configSnapshotDao().upsert(
            ConfigSnapshotEntity(id = "c2", scope = "SESSION", ownerId = "s2", payload = "{}"),
        )

        assertNotNull(db.configSnapshotDao().get("SESSION", "s1"))
        assertEquals(2, db.configSnapshotDao().listByScope("SESSION").size)

        db.configSnapshotDao().delete("SESSION", "s1")
        assertNull(db.configSnapshotDao().get("SESSION", "s1"))
        assertEquals(1, db.configSnapshotDao().listByScope("SESSION").size)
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
}
