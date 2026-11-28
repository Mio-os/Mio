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
    fun `opening the upgraded main database clears old records only once`(@TempDir dir: File) = runBlocking {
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
        open { it.assistantDao().upsert(assistant("old")) }
        // 把落盘库的 user_version 降为 59 模拟旧库升级触发 destructive rebuild
        open { database ->
            database.useWriterConnection { conn ->
                conn.usePrepared("PRAGMA user_version = 59") { it.step() }
            }
        }
        open {
            assertNull(it.assistantDao().getById("old"))
            it.assistantDao().upsert(assistant("after-upgrade"))
        }
        open { assertEquals("after-upgrade", it.assistantDao().getById("after-upgrade")?.id) }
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
