package com.mine.mio.core.repository

import com.mine.mio.core.comfy.WorkflowImport
import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.di.databaseJvmModule
import com.mine.mio.core.database.entity.AssistantEntity
import com.mine.mio.core.database.entity.PresetEntity
import com.mine.mio.core.domain.repository.AdvancedImageAccess
import com.mine.mio.core.domain.repository.AdvancedImageProfileRepository
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.generation.AdvancedImageProfile
import com.mine.mio.core.model.generation.AdvancedImageProtocol
import com.mine.mio.core.model.generation.ImageCreationMode
import com.mine.mio.core.model.generation.ImageCreationOrigin
import com.mine.mio.core.model.generation.ImageCreationSource
import com.mine.mio.core.network.comfy.ComfyClient
import com.mine.mio.core.repository.generation.ComfyImageJobsImpl
import java.io.File
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.koin.dsl.koinApplication

/**
 * 双核仓储层对齐回归测试（真实 SQLite + 真实磁盘期刊）：
 * 1. `PresetDao.observeAll()` 按 `(created_at ASC, name ASC)` 确定性排序，与 Rust `mio-db/src/presets.rs` 1:1 对齐；
 * 2. `ComfyImageJobsImpl.get/resume` 面对非法非 UUID 标识安全返回 null/no-op，绝不抛出 `IllegalArgumentException`；
 * 3. `RegexGroupRepositoryImpl.create(name, ownerAssistantId)` 保留可选归属助手 ID 并对空白归一化为 null。
 */
class PresetAndComfyParityTest {

    @Test
    fun `preset dao breaks created_at ties deterministically by name asc and preserves entries`(@TempDir root: File) = runBlocking {
        val dbDir = File(root, "db").apply { mkdirs() }
        val app = koinApplication { modules(databaseJvmModule(dbDir)) }
        try {
            val db = app.koin.get<MioDatabase>()
            val dao = db.presetDao()
            val repo = PresetRepositoryImpl(dao, db)

            // 相同 created_at 下故意乱序写入 Zebra / Alpha / Beta，验证稳定按 name ASC 排序
            val sameTs = 1_700_000_000_000L
            dao.upsert(PresetEntity(id = "p-z", name = "Zebra", createdAt = sameTs, updatedAt = sameTs))
            dao.upsert(PresetEntity(id = "p-a", name = "Alpha", createdAt = sameTs, updatedAt = sameTs))
            dao.upsert(PresetEntity(id = "p-b", name = "Beta", createdAt = sameTs, updatedAt = sameTs))
            dao.upsert(PresetEntity(id = "p-earlier", name = "Earlier", createdAt = sameTs - 10L, updatedAt = sameTs))

            val ordered = dao.observeAll().first().map { it.id to it.name }
            assertEquals(
                listOf(
                    "p-earlier" to "Earlier",
                    "p-a" to "Alpha",
                    "p-b" to "Beta",
                    "p-z" to "Zebra",
                ),
                ordered,
            )

            // 写入明细后验证 getById 返回完整 entries 且 upsert 往返不丢明细
            val fullPreset = TavernPreset(
                id = "p-a",
                name = "Alpha",
                entries = listOf(
                    PresetEntry(entryIndex = 0, identifier = "main", name = "Main", content = "You are Mio."),
                    PresetEntry(entryIndex = 1, identifier = "chatHistory", name = "History", marker = true),
                ),
            )
            repo.upsert(fullPreset)
            val loaded = repo.getById("p-a")
            assertNotNull(loaded)
            assertEquals(2, loaded!!.entries.size)
            assertEquals("You are Mio.", loaded.entries[0].content)
        } finally {
            runCatching { app.koin.get<MioDatabase>().close() }
            app.close()
        }
    }

    @Test
    fun `comfy image jobs returns null for non-uuid ids instead of crashing and loads valid jobs`(@TempDir root: File) = runBlocking {
        val flow = WorkflowImport.read(
            """{"1":{"class_type":"LoadImage","inputs":{"image":"input.png"}},"2":{"class_type":"SaveImage","inputs":{"images":["1",0]}}}""",
        )
        val profile = AdvancedImageProfile(
            id = "img-1",
            name = "ComfyUI",
            baseUrl = "http://127.0.0.1:8188",
            wireId = "workflow",
            protocol = AdvancedImageProtocol.COMFYUI,
            workflow = flow,
        )
        val profiles = object : AdvancedImageProfileRepository {
            override val profiles = flowOf(listOf(profile))
            override suspend fun access(id: String) = AdvancedImageAccess(profile, "")
            override suspend fun save(profile: AdvancedImageProfile, apiKey: String) = error("unused")
            override suspend fun delete(id: String) = error("unused")
        }
        val media = Proxy.newProxyInstance(
            MediaRepository::class.java.classLoader,
            arrayOf(MediaRepository::class.java),
        ) { _, _, _ -> error("unused") } as MediaRepository
        val jobs = ComfyImageJobsImpl(File(root, "journal"), profiles, ComfyClient(OkHttpClient()), media)

        // 反例：非法非 UUID 字符串与路径穿越字符串不得抛出 IllegalArgumentException
        assertNull(jobs.get("nonexistent", ""))
        assertNull(jobs.get("../etc/passwd", "owner"))
        jobs.resume("nonexistent", "")

        // 正例：正常提交的任务按真实 UUID + owner 可查回，跨 owner 返回 null
        val source = ImageCreationSource(ImageCreationMode.ADVANCED, "img-1", ImageCreationOrigin.LIBRARY, "cat")
        val submitted = jobs.submit(source, JsonObject(emptyMap()), owner = "session:s1", operation = "op-1")
        val found = jobs.get(submitted.id, "session:s1")
        assertNotNull(found)
        assertEquals(submitted.id, found!!.id)
        assertNull(jobs.get(submitted.id, "session:other"))
    }

    @Test
    fun `regex group repository preserves optional ownerAssistantId and normalizes blank to null`(@TempDir root: File) = runBlocking {
        val dbDir = File(root, "db-regex").apply { mkdirs() }
        val app = koinApplication { modules(databaseJvmModule(dbDir)) }
        try {
            val db = app.koin.get<MioDatabase>()
            db.assistantDao().upsert(AssistantEntity(id = "a-owner", name = "Owner", avatar = ""))
            val repo = RegexGroupRepositoryImpl(db.regexGroupDao())

            val ownedId = repo.create("Private Group", "  a-owner  ")
            val owned = repo.getById(ownedId)
            assertNotNull(owned)
            assertEquals("a-owner", owned!!.ownerAssistantId)

            val globalId = repo.create("Global Group", "   ")
            val global = repo.getById(globalId)
            assertNotNull(global)
            assertNull(global!!.ownerAssistantId)
        } finally {
            runCatching { app.koin.get<MioDatabase>().close() }
            app.close()
        }
    }
}
