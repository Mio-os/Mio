package com.mine.minechat.core.knowledge

import android.app.Application
import androidx.room.Room
import com.mine.minechat.core.domain.repository.EmbeddingRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.RerankRepository
import com.mine.minechat.core.knowledge.db.KnowledgeDatabase
import com.mine.minechat.core.knowledge.entity.KnowledgeBaseEntity
import com.mine.minechat.core.knowledge.entity.KnowledgeChunkEntity
import com.mine.minechat.core.knowledge.entity.KnowledgeDocumentEntity
import com.mine.minechat.core.knowledge.search.EmbeddingCodec
import com.mine.minechat.core.knowledge.search.FileAnnEngine
import com.mine.minechat.core.knowledge.search.VectorCandidateSearch
import com.mine.minechat.core.knowledge.search.ann.AnnIndexStore
import com.mine.minechat.core.knowledge.search.ann.VectorBucket
import com.mine.minechat.core.model.KnowledgeDocumentStatus
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class KnowledgeDocumentLifecycleTest {
    @get:Rule val temporary = TemporaryFolder()
    private lateinit var db: KnowledgeDatabase
    private val provider = Provider("provider", "测试服务", ProviderType.OpenAI)
    private val model = ModelInfo("embed", "embed", "测试模型", provider.id)

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), KnowledgeDatabase::class.java).build()
    }

    @After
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
        chunks.insertAll(List(600) { i ->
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
        ))
        val result = VectorCandidateSearch(db, ann = null)
            .rank(VectorBucket("kb", model.id, 2), floatArrayOf(1f, 0f), 2, 0f)
        assertEquals(600, result.count)
        assertEquals(1f, result.bestScore)
        assertEquals(listOf("chunk-5", "chunk-299"), result.candidates.map { it.first })
    }

    @Test
    fun deletingDocumentRemovesAnnIndexAndRequeriesSqlite() = runBlocking {
        db.knowledgeBaseDao().upsert(KnowledgeBaseEntity("kb", "测试库", embeddingModelId = model.id))
        val directory = temporary.newFolder()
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
    fun hybridFts5AndCjkSearchRescuesExactHitsAndRespectsDeletion() = runBlocking {
        db.knowledgeBaseDao().upsert(KnowledgeBaseEntity("kb", "测试库", embeddingModelId = model.id, threshold = 0.8f))
        // 向量故意给正交分（不达阈值 0.8），验证纯词法（FTS5 英文错误码 + CJK 专有名词）经 RRF 救回且删库即净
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
