package com.mine.minechat.core.memory.store

import android.app.Application
import androidx.room.Room
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.ConversationMemoryOwner
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.memory.db.MemoryDatabase
import com.mine.minechat.core.memory.tool.memoryFileTools
import com.mine.minechat.core.model.*
import java.lang.reflect.Proxy
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class MemoryBatchTest {
    private lateinit var db: MemoryDatabase
    private lateinit var repo: MemoryRepositoryImpl
    private val sessions = Proxy.newProxyInstance(SessionRepository::class.java.classLoader,
        arrayOf(SessionRepository::class.java)) { _, method, _ -> error(method.name) } as SessionRepository
    private val root = MemoryScope.session("root")
    private val global = MemoryScope.global()
    private val category = MemoryCategory.COMPREHENSIVE

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), MemoryDatabase::class.java).build()
        repo = MemoryRepositoryImpl(db.memoryFileDao(), db.memoryChangeDao())
    }

    private data class Change(val runId: String, val summary: String, val operation: String, val sourceFile: String, val forgotten: Boolean)

    private fun changes(scope: MemoryScope) = db.openHelper.readableDatabase.query(
        "SELECT runId, summary, operation, sourceFile, forgotten FROM memory_changes WHERE scopeType=? AND scopeId=? ORDER BY id DESC",
        arrayOf(scope.type.name, scope.id)
    ).use { rows -> buildList {
        while (rows.moveToNext()) add(Change(rows.getString(0), rows.getString(1), rows.getString(2), rows.getString(3), rows.getInt(4) != 0))
    } }

    @After fun close() = db.close()

    private suspend fun batch(message: String, at: Long = 1, owner: ConversationMemoryOwner = ConversationMemoryOwner(root.id, "assistant")) =
        MemoryBatch(UUID.randomUUID().toString(), root, listOf(message), owner, sessions, db, repo, mapOf(message to at)).also {
            it.call("memory_read")
        }

    private suspend fun MemoryBatch.call(toolName: String, vararg args: Pair<String, String>): ToolResultContent {
        val tool = memoryFileTools(sessions, repo).first { it.definition.name == toolName }
        val input = buildJsonObject { args.forEach { (k,v) -> put(k,v) } }
        return invoke(toolName, input, ToolCallContext(tool, toolName, input, id))
    }

    private suspend fun MemoryBatch.write(scope: String, content: String) {
        val result = call("memory_write", "name" to "偏好", "scope" to scope, "content" to content)
        assertFalse(result.text, result.isError)
    }

    @Test fun moveAndForgetPreserveOtherFactsAndRedactOriginalEvidence() = runBlocking {
        val first = batch("original")
        first.write("session", "水彩\n保留")
        first.commit()
        val move = batch("promotion", 2)
        move.write("global", "水彩")
        move.write("session", "保留")
        assertNull(repo.getFile(global, category, "偏好"))
        move.commit()
        assertEquals("保留", repo.getFile(root, category, "偏好")!!.content)
        assertEquals("从会话移入", changes(global).single().operation)
        assertEquals(move.id, changes(root).first().runId)
        val forget = batch("forget", 3)
        assertFalse(forget.call("memory_delete", "scope" to "global", "name" to "偏好", "forget" to "true").isError)
        forget.commit()
        assertTrue(changes(global).all { it.summary.isBlank() && it.forgotten })
        assertFalse(changes(root).any { it.summary == "水彩" })
        assertTrue(db.memoryChangeDao().forgottenSources("root").contains("original"))
        val replay = batch("original")
        replay.write("global", "水彩")
        assertThrows(IllegalStateException::class.java) { runBlocking { replay.commit() } }
        val later = batch("new-request", 4)
        later.write("global", "水彩")
        later.commit()
        assertEquals("水彩", repo.getFile(global, category, "偏好")!!.content)
    }

    @Test fun concurrentEditRollsBackWholeMoveAndReceipt() = runBlocking {
        val seed = batch("first")
        seed.write("session", "旧条目")
        seed.commit()
        val stale = batch("second")
        stale.write("global", "旧条目")
        stale.write("session", "其余")
        repo.writeFile(root, category, "偏好", "更新后的正文", null)
        assertThrows(MemoryVersionConflict::class.java) { runBlocking { stale.commit(recordReceipt = true) } }
        assertNull(repo.getFile(global, category, "偏好"))
        assertEquals("更新后的正文", repo.getFile(root, category, "偏好")!!.content)
        assertFalse(db.memoryRunDao().hasRunReceipt(stale.id))
        assertTrue(changes(global).isEmpty())
    }

    @Test fun olderSourceCannotReplaceANewerCorrection() = runBlocking {
        val newer = batch("newer", 50)
        newer.write("global", "黑白")
        newer.commit()
        val older = batch("older", 10)
        older.write("global", "彩色")
        assertThrows(MemoryVersionConflict::class.java) { runBlocking { older.commit() } }
        assertEquals("黑白", repo.getFile(global, category, "偏好")!!.content)
    }

    @Test fun globalPageCannotEditAssistantOrCommitOtherStagedWorkAfterError() = runBlocking {
        val restricted = batch("example", owner = ConversationMemoryOwner(null,null))
        restricted.write("global", "允许")
        assertTrue(restricted.call("memory_write","name" to "偏好","scope" to "assistant","content" to "越界").isError)
        assertThrows(IllegalStateException::class.java) { runBlocking { restricted.commit() } }
        assertTrue(repo.getFiles(global).isEmpty())
    }

    @Test fun fileOnlyReviewUsesTheActualSourceVersionAndScope() = runBlocking {
        repo.writeFile(global, category, "偏好", "水彩\n水彩", null)
        val onlyFiles = MemoryBatch("files", global, emptyList(), ConversationMemoryOwner(null, null), sessions, db, repo)
        val read = onlyFiles.call("memory_read", "scope" to "global", "names" to "偏好")
        val version = MemoryFile.versionOf("水彩\n水彩")
        val reference = "GLOBAL//COMPREHENSIVE/偏好@$version"
        assertTrue(read.text, reference in read.text)
        val result = onlyFiles.call("memory_write", "scope" to "global", "name" to "偏好",
            "content" to "水彩", "source" to reference)
        assertFalse(result.text, result.isError)
        assertEquals("水彩\n水彩", repo.getFile(global, category, "偏好")!!.content)
        onlyFiles.commit()
        assertEquals(reference, changes(global).single().sourceFile)
    }

    @Test fun openingV6RebuildsOnlyTheSelectedMemoryDatabase() {
        val context = RuntimeEnvironment.getApplication()
        val name = "memory-upgrade-" + UUID.randomUUID() + ".db"
        context.openOrCreateDatabase(name, 0, null).use { old ->
            old.execSQL("CREATE TABLE memory_file (obsolete TEXT)")
            old.execSQL("INSERT INTO memory_file VALUES ('旧记忆')")
            old.version = 6
        }
        val upgraded = Room.databaseBuilder(context, MemoryDatabase::class.java, name)
            .fallbackToDestructiveMigration(dropAllTables = true).allowMainThreadQueries().build()
        try {
            assertEquals(7, upgraded.openHelper.writableDatabase.version)
            runBlocking {
                assertTrue(upgraded.memoryFileDao().getByScope("GLOBAL", "").isEmpty())
                assertTrue(upgraded.memoryChangeDao().forgottenSources("root").isEmpty())
            }
        } finally {
            upgraded.close()
            context.deleteDatabase(name)
        }
    }
}
