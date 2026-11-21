package com.mine.minechat.core.database

import org.koin.android.ext.koin.androidContext
import androidx.room.Room
import com.mine.minechat.core.database.db.MineChatDatabase
import com.mine.minechat.core.database.entity.AssistantEntity
import com.mine.minechat.core.database.entity.MessageEntity
import com.mine.minechat.core.database.entity.MessagePartEntity
import com.mine.minechat.core.database.entity.SessionEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

// 消息树真库行为测试（Robolectric + 内存 Room）：排序、级联删、版本选中打真 SQL；伴侣文件 DaoCrudTest。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DaoBehaviorTest {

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

    @Test
    fun `opening the upgraded main database clears old records only once`() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val name = "minechat.db"
        suspend fun open(block: suspend (MineChatDatabase) -> Unit) {
            val graph = org.koin.dsl.koinApplication {
                modules(com.mine.minechat.core.database.di.databaseModule)
                androidContext(context)
            }
            val database = graph.koin.get<MineChatDatabase>()
            try { block(database) } finally { database.close(); graph.close() }
        }
        try {
            open { it.assistantDao().upsert(assistant("old")) }
            context.openOrCreateDatabase(name, 0, null).use { it.version = 59 }
            open {
                assertNull(it.assistantDao().getById("old"))
                it.assistantDao().upsert(assistant("after-upgrade"))
            }
            open { assertEquals("after-upgrade", it.assistantDao().getById("after-upgrade")?.id) }
        } finally { context.deleteDatabase(name) }
    }

    @Test
    fun `parent child list includes previously saved automation and memory conversations`() = runBlocking {
        db.assistantDao().upsert(assistant("a"))
        val dao = db.sessionDao()
        for (id in listOf("root", "other")) dao.upsert(session(id, "a"))
        for ((i, type) in listOf("SUBAGENT", "AUTO", "MEMORY").withIndex()) {
            dao.upsert(session("child-$type", "a").copy(parentSessionId = "root", sessionType = type, createdAt = i.toLong()))
        }
        dao.upsert(session("elsewhere", "a").copy(parentSessionId = "other", sessionType = "SUBAGENT"))
        assertEquals(listOf("child-MEMORY", "child-AUTO", "child-SUBAGENT"), dao.observeChildren("root").first().map { it.id })
    }

    private fun assistant(id: String, sort: Int = 0) = AssistantEntity(
        id = id, name = id, avatar = "", sortOrder = sort,
    )

    private fun session(
        id: String,
        assistantId: String,
        pinned: Boolean = false,
        updatedAt: Long = 0L,
    ) = SessionEntity(
        id = id, assistantId = assistantId, title = id,
        pinned = pinned, updatedAt = updatedAt,
    )

    private fun message(
        id: String,
        sessionId: String,
        parentId: String? = null,
        group: String? = null,
        version: Int = 0,
        selected: Boolean = true,
        createdAt: Long = 0L,
    ) = MessageEntity(
        id = id, sessionId = sessionId, role = "User", parentId = parentId,
        swipeGroupId = group, versionIndex = version, isSelected = selected,
        content = id, modelId = null, createdAt = createdAt,
    )

    private fun part(id: String, messageId: String, index: Int) = MessagePartEntity(
        id = id, messageId = messageId, type = "text", index = index, content = id,
    )

    @Test
    fun `session 按 pinned 与 updatedAt 倒排`() = runBlocking {
        db.assistantDao().upsert(assistant("a1"))
        db.sessionDao().upsert(session("s1", "a1", updatedAt = 100))
        db.sessionDao().upsert(session("s2", "a1", updatedAt = 200))
        db.sessionDao().upsert(session("s3", "a1", pinned = true, updatedAt = 10))

        val list = db.sessionDao().observeByAssistant("a1").first()
        assertEquals(listOf("s3", "s2", "s1"), list.map { it.id })
    }

    @Test
    fun `session 删除级联清掉消息与分片`() = runBlocking {
        db.assistantDao().upsert(assistant("a1"))
        db.sessionDao().upsert(session("s1", "a1"))
        db.messageDao().upsert(message("m1", "s1"))
        db.messagePartDao().insertAll(listOf(part("p1", "m1", 0)))

        db.sessionDao().deleteById("s1")

        assertTrue(db.messageDao().getBySession("s1").isEmpty())
        assertTrue(db.messagePartDao().getByMessage("m1").isEmpty())
    }

    @Test
    fun `session 重命名与置顶`() = runBlocking {
        db.assistantDao().upsert(assistant("a1"))
        db.sessionDao().upsert(session("s1", "a1"))
        db.sessionDao().rename("s1", "新标题")
        db.sessionDao().setPinned(listOf("s1"), true)

        val s = db.sessionDao().getById("s1")!!
        assertEquals("新标题", s.title)
        assertTrue(s.pinned)
    }

    @Test
    fun `message 父行删除级联删子树`() = runBlocking {
        db.assistantDao().upsert(assistant("a1"))
        db.sessionDao().upsert(session("s1", "a1"))
        db.messageDao().upsert(message("m1", "s1"))
        db.messageDao().upsert(message("m2", "s1", parentId = "m1"))

        db.messageDao().deleteById("m1")

        assertNull(db.messageDao().getById("m2"))
    }

    @Test
    fun `message 版本组只留一个选中并可切换`() = runBlocking {
        db.assistantDao().upsert(assistant("a1"))
        db.sessionDao().upsert(session("s1", "a1"))
        db.messageDao().upsert(message("m1", "s1", group = "g", version = 0))
        db.messageDao().upsert(message("m2", "s1", group = "g", version = 1, selected = false))

        db.messageDao().clearSelectedOfGroup("g")
        db.messageDao().select("m2")

        assertEquals("m2", db.messageDao().getSelectedOfGroup("g")?.id)
        assertEquals(
            listOf("m1", "m2"),
            db.messageDao().getVersionsOfGroup("g").map { it.id },
        )
    }

    @Test
    fun `message 按 created_at 升序读回`() = runBlocking {
        db.assistantDao().upsert(assistant("a1"))
        db.sessionDao().upsert(session("s1", "a1"))
        db.messageDao().upsert(message("m2", "s1", createdAt = 200))
        db.messageDao().upsert(message("m1", "s1", createdAt = 100))

        assertEquals(listOf("m1", "m2"), db.messageDao().getBySession("s1").map { it.id })
    }

    @Test
    fun `message_part 按 part_index 升序读回`() = runBlocking {
        db.assistantDao().upsert(assistant("a1"))
        db.sessionDao().upsert(session("s1", "a1"))
        db.messageDao().upsert(message("m1", "s1"))
        db.messagePartDao().insertAll(listOf(part("p2", "m1", 1), part("p1", "m1", 0)))

        assertEquals(listOf("p1", "p2"), db.messagePartDao().getByMessage("m1").map { it.id })
    }
}
