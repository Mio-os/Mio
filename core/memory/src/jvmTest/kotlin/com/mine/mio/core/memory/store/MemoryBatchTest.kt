package com.mine.mio.core.memory.store

import androidx.room.Room
import androidx.room.useReaderConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.ConversationMemoryOwner
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.memory.db.MemoryDatabase
import com.mine.mio.core.memory.di.inMemoryMemoryDatabase
import com.mine.mio.core.memory.tool.memoryFileTools
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryFile
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.core.model.ToolResultContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.lang.reflect.Proxy
import java.util.UUID

class MemoryBatchTest {
    private lateinit var db: MemoryDatabase
    private lateinit var repo: MemoryRepositoryImpl
    private val sessions = Proxy.newProxyInstance(
        SessionRepository::class.java.classLoader,
        arrayOf(SessionRepository::class.java),
    ) { _, method, _ -> error(method.name) } as SessionRepository
    private val root = MemoryScope.session("root")
    private val global = MemoryScope.global()
    private val category = MemoryCategory.COMPREHENSIVE

    @BeforeEach
    fun open() {
        db = inMemoryMemoryDatabase()
        repo = MemoryRepositoryImpl(db.memoryFileDao(), db.memoryChangeDao())
    }

    private data class Change(
        val runId: String,
        val summary: String,
        val operation: String,
        val sourceFile: String,
        val forgotten: Boolean,
    )

    private suspend fun changes(scope: MemoryScope): List<Change> = db.useReaderConnection { conn ->
        conn.usePrepared(
            "SELECT runId, summary, operation, sourceFile, forgotten FROM memory_changes WHERE scopeType=? AND scopeId=? ORDER BY id DESC",
        ) { stmt ->
            stmt.bindText(1, scope.type.name)
            stmt.bindText(2, scope.id)
            buildList {
                while (stmt.step()) {
                    add(
                        Change(
                            runId = stmt.getText(0),
                            summary = stmt.getText(1),
                            operation = stmt.getText(2),
                            sourceFile = stmt.getText(3),
                            forgotten = stmt.getInt(4) != 0,
                        ),
                    )
                }
            }
        }
    }

    @AfterEach
    fun close() = db.close()

    private suspend fun batch(
        message: String,
        at: Long = 1,
        owner: ConversationMemoryOwner = ConversationMemoryOwner(root.id, "assistant"),
    ) = MemoryBatch(UUID.randomUUID().toString(), root, listOf(message), owner, sessions, db, repo, mapOf(message to at)).also {
        it.call("memory_read")
    }

    private suspend fun MemoryBatch.call(toolName: String, vararg args: Pair<String, String>): ToolResultContent {
        val tool = memoryFileTools(sessions, repo).first { it.definition.name == toolName }
        val input = buildJsonObject { args.forEach { (k, v) -> put(k, v) } }
        return invoke(toolName, input, ToolCallContext(tool, toolName, input, id))
    }

    private suspend fun MemoryBatch.write(scope: String, content: String) {
        val result = call("memory_write", "name" to "偏好", "scope" to scope, "content" to content)
        assertFalse(result.isError, result.text)
    }

    @Test
    fun moveAndForgetPreserveOtherFactsAndRedactOriginalEvidence() = runBlocking {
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

    @Test
    fun concurrentEditRollsBackWholeMoveAndReceipt() = runBlocking {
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

    @Test
    fun olderSourceCannotReplaceANewerCorrection() = runBlocking {
        val newer = batch("newer", 50)
        newer.write("global", "黑白")
        newer.commit()
        val older = batch("older", 10)
        older.write("global", "彩色")
        assertThrows(MemoryVersionConflict::class.java) { runBlocking { older.commit() } }
        assertEquals("黑白", repo.getFile(global, category, "偏好")!!.content)
    }

    @Test
    fun globalPageCannotEditAssistantOrCommitOtherStagedWorkAfterError() = runBlocking {
        val restricted = batch("example", owner = ConversationMemoryOwner(null, null))
        restricted.write("global", "允许")
        assertTrue(restricted.call("memory_write", "name" to "偏好", "scope" to "assistant", "content" to "越界").isError)
        assertThrows(IllegalStateException::class.java) { runBlocking { restricted.commit() } }
        assertTrue(repo.getFiles(global).isEmpty())
    }

    @Test
    fun fileOnlyReviewUsesTheActualSourceVersionAndScope() = runBlocking {
        repo.writeFile(global, category, "偏好", "水彩\n水彩", null)
        val onlyFiles = MemoryBatch("files", global, emptyList(), ConversationMemoryOwner(null, null), sessions, db, repo)
        val read = onlyFiles.call("memory_read", "scope" to "global", "names" to "偏好")
        val version = MemoryFile.versionOf("水彩\n水彩")
        val reference = "GLOBAL//COMPREHENSIVE/偏好@$version"
        assertTrue(reference in read.text, read.text)
        val result = onlyFiles.call(
            "memory_write", "scope" to "global", "name" to "偏好",
            "content" to "水彩", "source" to reference,
        )
        assertFalse(result.isError, result.text)
        assertEquals("水彩\n水彩", repo.getFile(global, category, "偏好")!!.content)
        onlyFiles.commit()
        assertEquals(reference, changes(global).single().sourceFile)
    }

    @Test
    fun openingV6RebuildsOnlyTheSelectedMemoryDatabase(@TempDir dir: File) = runBlocking {
        val dbFile = File(dir, "memory-upgrade-${UUID.randomUUID()}.db")
        val driver = BundledSQLiteDriver()
        driver.open(dbFile.absolutePath).use { old ->
            old.execSQL("CREATE TABLE memory_file (obsolete TEXT)")
            old.execSQL("INSERT INTO memory_file VALUES ('旧记忆')")
            old.execSQL("PRAGMA user_version = 6")
        }
        val upgraded = Room.databaseBuilder<MemoryDatabase>(name = dbFile.absolutePath)
            .setDriver(driver)
            .setQueryCoroutineContext(Dispatchers.IO)
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()
        try {
            val version = upgraded.useReaderConnection { conn ->
                conn.usePrepared("PRAGMA user_version") { stmt -> if (stmt.step()) stmt.getInt(0) else -1 }
            }
            assertEquals(7, version)
            assertTrue(upgraded.memoryFileDao().getByScope("GLOBAL", "").isEmpty())
            assertTrue(upgraded.memoryChangeDao().forgottenSources("root").isEmpty())
        } finally {
            upgraded.close()
        }
    }
}
