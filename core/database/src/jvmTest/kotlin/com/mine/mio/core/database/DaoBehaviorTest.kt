package com.mine.mio.core.database

import androidx.room.useWriterConnection
import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.db.inWriteTransaction
import com.mine.mio.core.database.di.databaseJvmModule
import com.mine.mio.core.database.di.inMemoryMioDatabase
import com.mine.mio.core.database.entity.AssistantEntity
import com.mine.mio.core.database.entity.MessageEntity
import com.mine.mio.core.database.entity.MessagePartEntity
import com.mine.mio.core.database.entity.SessionEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.koin.dsl.koinApplication
import java.io.File

// 消息树与事务真库行为测试（纯 JVM + BundledSQLiteDriver，零 Robolectric）：
// 排序、级联删、版本选中、降级清库重建与嵌套写事务回滚直打真 SQLite；伴侣文件 DaoCrudTest。
class DaoBehaviorTest {

    private lateinit var db: MioDatabase

    @BeforeEach
    fun setUp() {
        db = inMemoryMioDatabase()
    }

    @AfterEach
    fun tearDown() {
        db.close()
    }

    @Test
    fun `unmigrated schema version mismatch fails fast instead of silently wiping data`(@TempDir dir: File) = runBlocking {
        suspend fun open(block: suspend (MioDatabase) -> Unit) {
            val graph = koinApplication { modules(databaseJvmModule(dir)) }
            val database = graph.koin.get<MioDatabase>()
            try {
                block(database)
            } finally {
                database.close()
                graph.close()
            }
        }
        open { it.assistantDao().upsert(assistant("keep")) }
        // 把落盘库的 user_version 设为 99 模拟未提供 Migration 的版本不匹配：Beta 1 起严禁静默清库
        open { database ->
            database.useWriterConnection { conn ->
                conn.usePrepared("PRAGMA user_version = 99") { it.step() }
            }
        }
        assertThrows(IllegalStateException::class.java) {
            runBlocking { open { it.assistantDao().getById("keep") } }
        }
    }

    @Test
    fun `inWriteTransaction supports re-entrant nesting and rolls back on failure`() = runBlocking {
        db.inWriteTransaction {
            db.assistantDao().upsert(assistant("outer-ok"))
            db.inWriteTransaction {
                db.assistantDao().upsert(assistant("inner-ok"))
            }
        }
        assertEquals(listOf("inner-ok", "outer-ok"), db.assistantDao().getAll().map { it.id }.sorted())

        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                db.inWriteTransaction {
                    db.assistantDao().upsert(assistant("will-rollback"))
                    db.inWriteTransaction {
                        db.assistantDao().upsert(assistant("inner-rollback"))
                        error("boom")
                    }
                }
            }
        }
        assertNull(db.assistantDao().getById("will-rollback"))
        assertNull(db.assistantDao().getById("inner-rollback"))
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
        slotId: String = id,
        slotOrder: Long = 10_000L,
        version: Int = 0,
        selected: Boolean = true,
        createdAt: Long = 0L,
    ) = MessageEntity(
        id = id, sessionId = sessionId, role = "User", slotId = slotId,
        slotOrder = slotOrder, versionIndex = version, isSelected = selected,
        preview = id, modelId = null, createdAt = createdAt,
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
    fun `message 单行删除不级联下游槽位，截断按 slot_order 清下游`() = runBlocking {
        db.assistantDao().upsert(assistant("a1"))
        db.sessionDao().upsert(session("s1", "a1"))
        db.messageDao().upsert(message("m1", "s1", slotOrder = 10_000L))
        db.messageDao().upsert(message("m2", "s1", slotOrder = 20_000L))
        db.messageDao().upsert(message("m3", "s1", slotOrder = 30_000L))

        db.messageDao().deleteById("m1")
        assertNull(db.messageDao().getById("m1"))
        assertEquals(listOf("m2", "m3"), db.messageDao().getBySession("s1").map { it.id })

        db.messageDao().deleteAfterSlotOrder("s1", 20_000L)
        assertEquals(listOf("m2"), db.messageDao().getBySession("s1").map { it.id })
    }

    @Test
    fun `message 槽位内只留一个选中并可切换`() = runBlocking {
        db.assistantDao().upsert(assistant("a1"))
        db.sessionDao().upsert(session("s1", "a1"))
        db.messageDao().upsert(message("m1", "s1", slotId = "slot-1", slotOrder = 10_000L, version = 0))
        db.messageDao().upsert(message("m2", "s1", slotId = "slot-1", slotOrder = 10_000L, version = 1, selected = false))

        db.messageDao().clearSelectedOfSlot("slot-1")
        db.messageDao().select("m2")

        assertEquals("m2", db.messageDao().getSelectedOfSlot("slot-1")?.id)
        assertEquals(
            listOf("m1", "m2"),
            db.messageDao().getVersionsOfSlot("slot-1").map { it.id },
        )
    }

    @Test
    fun `message 按 slot_order 与 version_index 升序读回`() = runBlocking {
        db.assistantDao().upsert(assistant("a1"))
        db.sessionDao().upsert(session("s1", "a1"))
        db.messageDao().upsert(message("m2", "s1", slotOrder = 20_000L, createdAt = 100))
        db.messageDao().upsert(message("m1", "s1", slotOrder = 10_000L, createdAt = 200))

        assertEquals(listOf("m1", "m2"), db.messageDao().getBySession("s1").map { it.id })
        assertEquals(20_000L, db.messageDao().maxSlotOrder("s1"))
        assertEquals(20_000L, db.messageDao().minSlotOrderAfter("s1", 10_000L))
    }

    @Test
    fun `message_part 按 part_index 升序读回`() = runBlocking {
        db.assistantDao().upsert(assistant("a1"))
        db.sessionDao().upsert(session("s1", "a1"))
        db.messageDao().upsert(message("m1", "s1"))
        db.messagePartDao().insertAll(listOf(part("p2", "m1", 1), part("p1", "m1", 0)))

        assertEquals(listOf("p1", "p2"), db.messagePartDao().getByMessage("m1").map { it.id })
    }

    @Test
    fun `searchContent 过滤 native_state 分片不泄露原始协议载荷`() = runBlocking {
        db.assistantDao().upsert(assistant("a1"))
        db.sessionDao().upsert(session("s1", "a1"))
        db.messageDao().upsert(message("m1", "s1"))
        db.messagePartDao().insertAll(
            listOf(
                MessagePartEntity("p-text", "m1", "text", 0, "包含关键字 shared_needle 的可见正文"),
                MessagePartEntity(
                    "p-native-1",
                    "m1",
                    "native_state",
                    1,
                    """{"protocol":"claude","payload":{"token":"shared_needle","only":"native_secret_only"}}""",
                ),
            ),
        )

        val sharedHits = db.messagePartDao().searchContent("%shared_needle%", "s1", 10)
        assertEquals(1, sharedHits.size)
        assertEquals("text", sharedHits.single().partType)

        val secretHits = db.messagePartDao().searchContent("%native_secret_only%", null, 10)
        assertTrue(secretHits.isEmpty(), "native_state 绝不得被全文检索命中：$secretHits")
    }
}
