package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.AssistantDao
import com.mine.mio.core.database.dao.SessionDao
import com.mine.mio.core.database.entity.AssistantEntity
import com.mine.mio.core.database.entity.SessionEntity
import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.repository.OrphanCategory
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryFile
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.core.model.MemoryWriteResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

// 验证硬连接清理器（PrivateImageCleaner）与数据详情页手动孤儿扫描/清理（StorageCleanerRepositoryImpl）：
// 1) scanOrphans 只读不删；cleanOrphans 只删已失主硬连接与过期暂存；
// 2) 软引用资产（workenv/envs、GLOBAL 记忆、有效插件 .data）100% 不受影响。
class StorageCleanerRepositoryTest {

    private fun oldFile(root: File, rel: String, content: String = "data"): File =
        File(root, rel).apply {
            parentFile?.mkdirs()
            writeText(content)
            setLastModified(System.currentTimeMillis() - 3_600_000L)
        }

    @Test
    fun `PrivateImageCleaner 实时删无引用旧头像且保护被共享头像`() = runBlocking {
        val filesDir = Files.createTempDirectory("img-clean-test").toFile()
        val av1 = oldFile(filesDir, "avatars/av1.jpg")
        val av2 = oldFile(filesDir, "avatars/av2.jpg")
        val external = oldFile(filesDir, "workenv/envs/e1/files/keep.jpg")
        val assistants = FakeAssistantDao(
            listOf(assistant("a1", avatar = av2.absolutePath)),
        )
        val cleaner = PrivateImageCleaner(filesDir, assistants, userAvatarProvider = { "" })

        cleaner.deleteIfUnreferenced(av1.absolutePath, av2.absolutePath, external.absolutePath)
        assertFalse(av1.exists())
        assertTrue(av2.exists())
        assertTrue(external.exists())
    }

    @Test
    fun `scanOrphans 只读检测七类孤儿且 cleanOrphans 严守软引用不删红线`() = runBlocking {
        val filesDir = Files.createTempDirectory("orphan-clean-test").toFile()
        val liveAvatar = oldFile(filesDir, "avatars/live.jpg")
        val deadAvatar = oldFile(filesDir, "avatars/dead.jpg")
        val liveBg = oldFile(filesDir, "backgrounds/live_bg.jpg")
        val deadBg = oldFile(filesDir, "backgrounds/dead_bg.jpg")
        val liveUpload = oldFile(filesDir, "upload/live.png")
        val deadUpload = oldFile(filesDir, "upload/dead.png")

        val liveLog = oldFile(filesDir, "session-log/s-live.jsonl", """{"hash":"aabbccdd1122"}""")
        val deadLog = oldFile(filesDir, "session-log/s-dead.jsonl", """{"hash":"deadbeef9999"}""")
        val liveBlob = oldFile(filesDir, "session-log/blobs/aabbccdd1122.json", "{}")
        val deadBlob = oldFile(filesDir, "session-log/blobs/deadbeef9999.json", "{}")

        val deadTodo = oldFile(filesDir, "todo/s-dead.json", "[]")
        val liveTodo = oldFile(filesDir, "todo/s-live.json", "[]")
        val deadInbox = oldFile(filesDir, "session-log/inbox/s-dead.inbox.json", "[]")

        // 插件：live_p 有效（保留 .data），removed_p 已无程序目录（.data 属于孤儿）
        oldFile(filesDir, "plugins/live_p/manifest.json", "{}")
        val livePluginData = oldFile(filesDir, "plugins/.data/live_p/config.json", "{}")
        val orphanPluginData = oldFile(filesDir, "plugins/.data/removed_p/config.json", "{}")
        val staleStage = oldFile(filesDir, "plugin-staging/stage-old/manifest.json", "{}")
        staleStage.parentFile?.setLastModified(System.currentTimeMillis() - 3_600_000L)

        // 工作区：envs/<uuid> 是软引用资产绝不能碰；workenv/tmp 过期下载可清
        val softWorkenv = oldFile(filesDir, "workenv/envs/env-1/files/app.kt", "fun main(){}")
        val staleWorkenvTmp = oldFile(filesDir, "workenv/tmp/alpine.tar.gz", "tmp")

        val assistants = FakeAssistantDao(listOf(assistant("a-live", avatar = liveAvatar.absolutePath)))
        val sessions = FakeSessionDao(listOf("s-live"))
        val parts = StubAttachmentPartDao(listOf("file://${liveUpload.absolutePath}"))
        val memory = FakeMemoryRepo(
            mutableMapOf(
                MemoryScope.global() to mutableListOf(memFile("global_note")),
                MemoryScope.session("s-live") to mutableListOf(memFile("live_note")),
                MemoryScope.session("s-dead") to mutableListOf(memFile("dead_session_note")),
                MemoryScope.workspace("w-dead") to mutableListOf(memFile("dead_ws_note")),
            ),
        )
        val imageCleaner = PrivateImageCleaner(
            filesDir = filesDir,
            assistantDao = assistants,
            userAvatarProvider = { "" },
            backgroundPathsProvider = { listOf(liveBg.absolutePath) },
        )
        val repo = StorageCleanerRepositoryImpl(
            filesDir = filesDir,
            sessionDao = sessions,
            assistantDao = assistants,
            messagePartDao = parts,
            memory = memory,
            imageCleaner = imageCleaner,
            liveWorkEnvIdsProvider = { setOf("env-1") },
        )

        val scan = repo.scanOrphans()
        val foundCats = scan.categories.map { it.category }.toSet()
        assertEquals(OrphanCategory.entries.toSet(), foundCats)
        // scanOrphans 必须严格只读
        assertTrue(deadAvatar.exists())
        assertTrue(deadLog.exists())
        assertTrue(orphanPluginData.exists())

        val cleaned = repo.cleanOrphans()
        assertTrue(cleaned.deletedItems >= 10)
        assertTrue(cleaned.freedBytes > 0L)

        // 硬连接孤儿与过期暂存全部清干净
        assertFalse(deadAvatar.exists())
        assertFalse(deadBg.exists())
        assertFalse(deadUpload.exists())
        assertFalse(deadLog.exists())
        assertFalse(deadBlob.exists())
        assertFalse(deadTodo.exists())
        assertFalse(deadInbox.exists())
        assertFalse(orphanPluginData.exists())
        assertFalse(staleStage.exists())
        assertFalse(staleWorkenvTmp.exists())
        assertTrue(memory.getFiles(MemoryScope.session("s-dead")).isEmpty())
        assertTrue(memory.getFiles(MemoryScope.workspace("w-dead")).isEmpty())

        // 现存引用与全部软引用资产 100% 完好
        assertTrue(liveAvatar.exists())
        assertTrue(liveBg.exists())
        assertTrue(liveUpload.exists())
        assertTrue(liveLog.exists())
        assertTrue(liveBlob.exists())
        assertTrue(liveTodo.exists())
        assertTrue(livePluginData.exists())
        assertTrue(softWorkenv.exists())
        assertEquals(1, memory.getFiles(MemoryScope.global()).size)
        assertEquals(1, memory.getFiles(MemoryScope.session("s-live")).size)

        // 再扫一遍必须全空
        assertTrue(repo.scanOrphans().isEmpty)
    }

    private fun assistant(id: String, avatar: String = "") = AssistantEntity(
        id = id, name = id, avatar = avatar, createdAt = 1L, updatedAt = 1L,
    )

    private fun memFile(name: String) = MemoryFile(MemoryCategory.COMPREHENSIVE, name, "body-$name", updatedAt = 1L)

    private class FakeAssistantDao(private val rows: List<AssistantEntity>) : AssistantDao {
        override fun observeAll() = flowOf(rows)
        override suspend fun getAll() = rows
        override suspend fun getById(id: String) = rows.firstOrNull { it.id == id }
        override suspend fun upsert(assistant: AssistantEntity) = Unit
        override suspend fun delete(assistant: AssistantEntity) = Unit
        override suspend fun clearOrphanModelOverride(path: String) = 0
    }

    private class FakeSessionDao(private val ids: List<String>) : SessionDao {
        override suspend fun allSessionIds() = ids
        override fun observeByAssistant(assistantId: String): Flow<List<SessionEntity>> = flowOf(emptyList())
        override fun observeAllMain(): Flow<List<SessionEntity>> = flowOf(emptyList())
        override suspend fun latestWithMessages(assistantId: String): SessionEntity? = null
        override fun observeChildren(parentSessionId: String): Flow<List<SessionEntity>> = flowOf(emptyList())
        override suspend fun idsByAssistant(assistantId: String) = emptyList<String>()
        override suspend fun mainSessionIds() = ids
        override suspend fun subtreeIds(rootId: String) = emptyList<String>()
        override suspend fun getById(id: String): SessionEntity? = null
        override fun observeById(id: String): Flow<SessionEntity?> = flowOf(null)
        override suspend fun upsert(session: SessionEntity) = Unit
        override suspend fun deleteById(id: String) = Unit
        override suspend fun deleteByIds(ids: List<String>) = Unit
        override suspend fun touch(id: String, timestamp: Long) = Unit
        override suspend fun setPinned(ids: List<String>, pinned: Boolean) = Unit
        override suspend fun rename(id: String, title: String) = Unit
        override suspend fun setAssistant(id: String, assistantId: String?) = Unit
        override suspend fun sweepOrphanChildren() = Unit
        override suspend fun derivedIdsExpiredBefore(cutoff: Long) = emptyList<String>()
        override suspend fun sweepEmptySessions(keep: List<String>, cutoff: Long) = Unit
        override suspend fun countMainSessions(): Int = ids.size
        override suspend fun countDerivedSessions(): Int = 0
        override suspend fun countMainByAssistant(): List<com.mine.mio.core.database.dao.AssistantSessionCountRow> = emptyList()
    }

    private class StubAttachmentPartDao(private val paths: List<String>) : com.mine.mio.core.database.dao.MessagePartDao {
        override suspend fun loadAllAttachmentPaths(types: List<String>) = paths
        override suspend fun getByMessage(messageId: String) = emptyList<com.mine.mio.core.database.entity.MessagePartEntity>()
        override suspend fun getBySession(sessionId: String) = emptyList<com.mine.mio.core.database.entity.MessagePartEntity>()
        override suspend fun getByMessages(ids: List<String>) = emptyList<com.mine.mio.core.database.entity.MessagePartEntity>()
        override suspend fun getWindowSizes(ids: List<String>) = emptyList<com.mine.mio.core.database.dao.MessageWindowSize>()
        override suspend fun insertAll(parts: List<com.mine.mio.core.database.entity.MessagePartEntity>) = Unit
        override suspend fun deleteByMessage(messageId: String) = Unit
        override suspend fun countContentParts(messageId: String) = 0
        override suspend fun loadUsageAggRows() = emptyList<com.mine.mio.core.database.dao.PartUsageAggRow>()
        override suspend fun loadFilePathRows(types: List<String>) = emptyList<com.mine.mio.core.database.dao.PartFilePathRow>()
        override fun observeImageReferences() = flowOf(emptyList<com.mine.mio.core.database.dao.ImageReferenceRow>())
        override suspend fun loadImageSessionReferences() = emptyList<com.mine.mio.core.database.dao.ImageSessionReferenceRow>()
        override suspend fun firstImageMessageTime(reference: String): Long? = null
        override suspend fun isAttachmentReferenced(types: List<String>, path: String) = false
        override suspend fun loadBlobSentinelContents() = emptyList<String>()
        override suspend fun searchContent(pattern: String, sessionId: String?, limit: Int) = emptyList<com.mine.mio.core.database.dao.PartSearchRow>()
    }

    private class FakeMemoryRepo(private val store: MutableMap<MemoryScope, MutableList<MemoryFile>>) : MemoryRepository {
        override fun filesFlow(scope: MemoryScope) = flowOf(store[scope].orEmpty())
        override suspend fun getFiles(scope: MemoryScope) = store[scope].orEmpty()
        override suspend fun getFile(scope: MemoryScope, category: MemoryCategory, name: String) = store[scope]?.firstOrNull { it.name == name }
        override suspend fun writeFile(scope: MemoryScope, category: MemoryCategory, name: String, content: String, ifVersion: String?) = MemoryWriteResult.Rejected("unused")
        override suspend fun replaceInFile(scope: MemoryScope, category: MemoryCategory, name: String, oldStr: String, newStr: String, ifVersion: String?) = MemoryWriteResult.Rejected("unused")
        override suspend fun appendToFile(scope: MemoryScope, category: MemoryCategory, name: String, line: String, ifVersion: String?) = MemoryWriteResult.Rejected("unused")
        override suspend fun deleteFile(scope: MemoryScope, category: MemoryCategory, name: String, ifVersion: String?) = MemoryWriteResult.Rejected("unused")
        override suspend fun updateFileFields(scope: MemoryScope, category: MemoryCategory, name: String, newName: String, description: String, aliases: List<String>, body: String) = MemoryWriteResult.Rejected("unused")
        override suspend fun deleteScopeFiles(scope: MemoryScope) { store.remove(scope) }
        override suspend fun setPinned(scope: MemoryScope, category: MemoryCategory, name: String, pinned: Boolean) = Unit
        override suspend fun reorder(scope: MemoryScope, category: MemoryCategory, orderedNames: List<String>) = Unit
        override suspend fun deleteSessionMemory(sessionId: String) { store.remove(MemoryScope.session(sessionId)) }
        override suspend fun listNonGlobalScopes() = store.keys.filter { it.type != com.mine.mio.core.model.MemoryScopeType.GLOBAL }
    }
}
