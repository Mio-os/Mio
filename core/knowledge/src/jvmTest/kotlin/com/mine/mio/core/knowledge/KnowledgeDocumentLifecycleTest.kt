package com.mine.mio.core.knowledge

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.mine.mio.core.domain.repository.EmbeddingRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.RerankRepository
import com.mine.mio.core.knowledge.db.KnowledgeDatabase
import com.mine.mio.core.knowledge.di.inMemoryKnowledgeDatabase
import com.mine.mio.core.knowledge.entity.KnowledgeBaseEntity
import com.mine.mio.core.knowledge.entity.KnowledgeChunkEntity
import com.mine.mio.core.knowledge.entity.KnowledgeDocumentEntity
import com.mine.mio.core.knowledge.search.EmbeddingCodec
import com.mine.mio.core.knowledge.search.FileAnnEngine
import com.mine.mio.core.knowledge.search.KnowledgeFtsIndex
import com.mine.mio.core.knowledge.search.VectorCandidateSearch
import com.mine.mio.core.knowledge.search.ann.AnnIndexStore
import com.mine.mio.core.knowledge.search.ann.VectorBucket
import com.mine.mio.core.model.KnowledgeDocumentStatus
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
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

class KnowledgeDocumentLifecycleTest {
    private lateinit var db: KnowledgeDatabase
    private val provider = Provider("provider", "测试服务", ProviderType.OpenAI)
    private val model = ModelInfo("embed", "embed", "测试模型", provider.id)

    @BeforeEach
    fun open() {
        db = inMemoryKnowledgeDatabase()
    }

    @AfterEach
    fun close() {
        db.close()
    }

    @Test
    fun originalAndVectorsFollowTheDocumentLifecycle() = runBlocking {
        db.knowledgeBaseDao().upsert(KnowledgeBaseEntity("kb", "测试库", embeddingModelId = model.id))
        val repo = repository { texts -> texts.map { floatArrayOf(1f, 0f) } }
        val original = " ".repeat(65_535) + "😀\r\n\r\n# 源码\n  留白  \n"
        repo.importFile("kb", "原名.md", "text/markdown", original.encodeToByteArray())
        repo.importFile("kb", "另一份.txt", "text/plain", "另外一份".encodeToByteArray())

        val first = db.knowledgeDocumentDao().getByKb("kb").single { it.name == "原名.md" }
        assertEquals(original, repo.readDocumentSource(first.id)?.text)
        assertEquals(2, db.knowledgeDocumentDao().readSource(first.id).size)
        val indexed = db.knowledgeChunkDao().getByDoc(first.id).single()
        assertTrue(indexed.embedding != null)

        repo.renameDocument(first.id, "新名字.md")
        assertEquals("新名字.md", repo.readDocumentSource(first.id)?.name)
        assertEquals(indexed, db.knowledgeChunkDao().getByDoc(first.id).single())
        repo.deleteDocument(first.id)
        assertNull(repo.readDocumentSource(first.id))
        assertTrue(db.knowledgeDocumentDao().readSource(first.id).isEmpty())
        assertTrue(db.knowledgeChunkDao().getByDoc(first.id).isEmpty())
        assertEquals(listOf("另一份.txt"), repo.search("kb", "内容").hits.map { it.docName })
    }

    @Test
    fun deletingDuringIndexingCannotResurrectTheDocument() = runBlocking {
        db.knowledgeBaseDao().upsert(KnowledgeBaseEntity("kb", "测试库", embeddingModelId = model.id))
        val embeddingStarted = CompletableDeferred<Unit>()
        val resumeEmbedding = CompletableDeferred<Unit>()
        val repo = repository { texts ->
            embeddingStarted.complete(Unit)
            resumeEmbedding.await()
            texts.map { floatArrayOf(1f, 0f) }
        }
        withTimeout(10_000) {
            val importing = async { repo.importFile("kb", "等待.txt", "text/plain", "等待索引".encodeToByteArray()) }
            embeddingStarted.await()
            val doc = db.knowledgeDocumentDao().getByKb("kb").single()
            assertEquals(KnowledgeDocumentStatus.INDEXING.name, doc.status)
            assertEquals("等待索引", repo.readDocumentSource(doc.id)?.text)
            repo.deleteDocument(doc.id)
            resumeEmbedding.complete(Unit)
            importing.await()
            assertNull(db.knowledgeDocumentDao().getById(doc.id))
            assertTrue(db.knowledgeChunkDao().getByDoc(doc.id).isEmpty())
            assertTrue(db.knowledgeDocumentDao().readSource(doc.id).isEmpty())
        }
    }

    @Test
    fun exactScanPaginatesAndKeepsStableTopScores() = runBlocking {
        db.knowledgeBaseDao().upsert(KnowledgeBaseEntity("kb", "测试库"))
        db.knowledgeDocumentDao().insert(KnowledgeDocumentEntity("doc", "kb", "多页.txt"))
        val chunks = db.knowledgeChunkDao()
        chunks.insertAll(
            List(600) { i ->
                val direction = if (i in listOf(5, 299, 597)) 1f else -1f
                KnowledgeChunkEntity(
                    id = "chunk-$i", docId = "doc", kbId = "kb", text = "块",
                    embedding = EmbeddingCodec.encode(floatArrayOf(direction, 0f)),
                    model = model.id, dim = 2,
                )
            } + KnowledgeChunkEntity(
                id = "stale", docId = "doc", kbId = "kb", text = "陈旧块",
                embedding = EmbeddingCodec.encode(floatArrayOf(1f, 0f)),
                model = "old-model", dim = 2,
            ),
        )
        val result = VectorCandidateSearch(db, ann = null)
            .rank(VectorBucket("kb", model.id, 2), floatArrayOf(1f, 0f), 2, 0f)
        assertEquals(600, result.count)
        assertEquals(1f, result.bestScore)
        assertEquals(listOf("chunk-5", "chunk-299"), result.candidates.map { it.first })
    }

    @Test
    fun deletingDocumentRemovesAnnIndexAndRequeriesSqlite(@TempDir directory: File) = runBlocking {
        db.knowledgeBaseDao().upsert(KnowledgeBaseEntity("kb", "测试库", embeddingModelId = model.id))
        val ann = AnnIndexStore(directory, { "database" }, FileAnnEngine(), this)
        val repo = repository(ann) { texts -> texts.map { floatArrayOf(1f, 0f) } }
        repo.importFile("kb", "删除.txt", "text/plain", "删除内容".encodeToByteArray())
        repo.importFile("kb", "保留.txt", "text/plain", "保留内容".encodeToByteArray())
        val ranker = VectorCandidateSearch(db, ann, annMinimum = 1)
        val bucket = VectorBucket("kb", model.id, 2)
        val queryVector = floatArrayOf(1f, 0f)
        assertEquals(2, ranker.rank(bucket, queryVector, 2, 0f).count)
        withTimeout(5_000) {
            while (directory.listFiles().orEmpty().none { it.extension == "ann" }) delay(10)
        }
        val deleted = db.knowledgeDocumentDao().getByKb("kb").single { it.name == "删除.txt" }
        val deletedChunk = db.knowledgeChunkDao().getByDoc(deleted.id).single().id
        assertEquals(deletedChunk, ranker.rank(bucket, queryVector, 2, 0f).candidates.first().first)

        repo.deleteDocument(deleted.id)
        assertTrue(directory.listFiles().orEmpty().isEmpty())
        assertNull(repo.readDocumentSource(deleted.id))
        val afterDelete = ranker.rank(bucket, queryVector, 2, 0f)
        assertEquals(1, afterDelete.count)
        assertTrue(afterDelete.candidates.none { it.first == deletedChunk })
    }

    @Test
    fun hybridFts4AndCjkSearchRescuesExactHitsAndRespectsDeletion() = runBlocking {
        db.knowledgeBaseDao().upsert(KnowledgeBaseEntity("kb", "测试库", embeddingModelId = model.id, threshold = 0.8f))
        val repo = repository { texts ->
            texts.map { text -> if (text.contains("排查")) floatArrayOf(1f, 0f) else floatArrayOf(0f, 1f) }
        }
        repo.importFile("kb", "错误手册.txt", "text/plain", "网关异常 ERR_4042 对应无状态握手超时".encodeToByteArray())
        repo.importFile("kb", "无关.txt", "text/plain", "普通日常说明文档".encodeToByteArray())

        val hitByCode = repo.search("kb", "排查 ERR_4042")
        assertEquals(listOf("错误手册.txt"), hitByCode.hits.map { it.docName })

        val hitByCjk = repo.search("kb", "排查 无状态握手")
        assertEquals(listOf("错误手册.txt"), hitByCjk.hits.map { it.docName })

        val doc = db.knowledgeDocumentDao().getByKb("kb").single { it.name == "错误手册.txt" }
        repo.deleteDocument(doc.id)
        assertTrue(repo.search("kb", "排查 ERR_4042").hits.isEmpty())
    }

    @Test
    fun roomKnowledgeDatabaseOpensRustSchemaAndCoexistsWithFts5(@TempDir tempDir: File) = runBlocking {
        val schemaRs = File("../../core-rs/crates/mio-knowledge/src/knowledge_schema.rs")
        assertTrue(schemaRs.isFile, "knowledge_schema.rs not found at ${schemaRs.absolutePath}")
        val src = schemaRs.readText()
        val ddlMatch = Regex("""const SCHEMA_SQL: &str = r#"([\s\S]*?)"#;""").find(src)
        val rustDdl = requireNotNull(ddlMatch?.groupValues?.get(1))
        val hashMatch = Regex("""KNOWLEDGE_ROOM_IDENTITY_HASH: &str = "([0-9a-f]+)";""").find(src)
        val rustHash = requireNotNull(hashMatch?.groupValues?.get(1))

        val dbFile = File(tempDir, "rust_created_knowledge.db")
        val driver = BundledSQLiteDriver()
        driver.open(dbFile.absolutePath).use { conn ->
            for (stmt in rustDdl.split(';')) {
                val trimmed = stmt.trim().lines().filterNot { it.trimStart().startsWith("--") }.joinToString("\n").trim()
                if (trimmed.isNotEmpty()) {
                    conn.prepare(trimmed).use { it.step() }
                }
            }
            conn.prepare(
                "INSERT OR REPLACE INTO room_master_table (id, identity_hash) VALUES (42, '$rustHash')",
            ).use { it.step() }
            conn.prepare("PRAGMA user_version = 1").use { it.step() }
            conn.prepare(
                "INSERT INTO knowledge_base (id, name, embedding_model_id, rerank_model_id, top_k, threshold, dimensions, created_at) " +
                    "VALUES ('kb_rust', 'Rust 知识库', '', '', 5, 0.5, NULL, 1000)",
            ).use { it.step() }
        }

        val roomDb = Room.databaseBuilder<KnowledgeDatabase>(name = dbFile.absolutePath)
            .setDriver(driver)
            .setQueryCoroutineContext(Dispatchers.IO)
            .addCallback(KnowledgeFtsIndex.callback())
            .build()
        try {
            val base = roomDb.knowledgeBaseDao().getById("kb_rust")
            assertEquals("Rust 知识库", base?.name)
            // JVM 写入文档并触发 FTS4 触发器，与 Rust FTS5 表共存零冲突
            roomDb.knowledgeDocumentDao().insert(
                KnowledgeDocumentEntity("doc_jvm", "kb_rust", "a.txt", "text/plain", 4, 1, "READY", "", 1001),
            )
            roomDb.knowledgeChunkDao().insertAll(
                listOf(KnowledgeChunkEntity("chk_1", "doc_jvm", "kb_rust", "Mio 互通验证", null, null, null, 1001)),
            )
            assertEquals(1, roomDb.knowledgeChunkDao().getByDoc("doc_jvm").size)
        } finally {
            roomDb.close()
        }
    }

    @Test
    fun cancellingLazyFts4InitDoesNotPoisonInitializedDbsAndNextSearchSucceeds(@TempDir tempDir: File) = runBlocking {
        // Fresh Room DB WITHOUT KnowledgeFtsIndex.callback() so knowledge_chunk_fts does NOT exist yet
        val lazyDb = Room.databaseBuilder<KnowledgeDatabase>(name = File(tempDir, "lazy_fts_cancel.db").absolutePath)
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        try {
            lazyDb.knowledgeBaseDao().upsert(KnowledgeBaseEntity("kb1", "LazyKB", embeddingModelId = model.id))
            lazyDb.knowledgeDocumentDao().insert(
                KnowledgeDocumentEntity("doc1", "kb1", "manual.txt", "text/plain", 32, 1, "READY", "", 1000L),
            )
            lazyDb.knowledgeChunkDao().insertAll(
                listOf(KnowledgeChunkEntity("chk_cancel_1", "doc1", "kb1", "sentinel_token_xyz987", null, null, null, 1001L)),
            )

            // First call runs under an already-cancelled Job -> must rethrow CancellationException and NOT poison initializedDbs
            val cancelledJob = Job().apply { cancel() }
            assertThrows(CancellationException::class.java) {
                runBlocking {
                    withContext(cancelledJob) {
                        KnowledgeFtsIndex.ensureInitialized(lazyDb)
                    }
                }
            }
            assertFalse(
                KnowledgeFtsIndex.isInitializedForTest(lazyDb),
                "取消懒初始化后绝不可将 db 永久留在 initializedDbs 中",
            )

            // Subsequent search must lazily initialize FTS4, backfill existing chunk, and return hit
            val hits = KnowledgeFtsIndex.search(lazyDb, "kb1", "sentinel_token_xyz987", limit = 5)
            assertEquals(listOf("chk_cancel_1"), hits.map { it.first })
            assertTrue(KnowledgeFtsIndex.isInitializedForTest(lazyDb))
        } finally {
            lazyDb.close()
        }
    }

    private fun repository(
        ann: AnnIndexStore? = null,
        embed: suspend (List<String>) -> List<FloatArray>,
    ) = KnowledgeIndexRepositoryImpl(
        ann = ann,
        db = db,
        embeddingRepo = object : EmbeddingRepository {
            override suspend fun embed(provider: Provider, modelName: String, texts: List<String>, dimensions: Int?) =
                embed(texts)
        },
        rerankRepo = object : RerankRepository {
            override suspend fun rerank(
                provider: Provider, modelName: String, query: String, documents: List<String>, topN: Int,
            ) = error("精排未启用")
        },
        modelRepo = object : ModelRepository {
            override val models = flowOf(listOf(model))
            override fun modelsSnapshot() = listOf(model)
            override suspend fun getById(id: String) = model.takeIf { it.id == id }
            override suspend fun getByProvider(providerId: String) = listOf(model)
            override suspend fun upsert(model: ModelInfo) = error("测试模型只读")
            override suspend fun delete(id: String) = error("测试模型只读")
        },
        providerRepo = object : ProviderRepository {
            override val providers = flowOf(listOf(provider))
            override suspend fun getById(id: String) = provider.takeIf { it.id == id }
            override suspend fun upsert(provider: Provider) = error("测试服务只读")
            override suspend fun delete(id: String) = error("测试服务只读")
            override suspend fun reorder(orderedIds: List<String>) = error("测试服务只读")
        },
    )
}
