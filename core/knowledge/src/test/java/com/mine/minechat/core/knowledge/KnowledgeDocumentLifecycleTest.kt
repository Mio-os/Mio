package com.mine.minechat.core.knowledge

import android.app.Application
import androidx.room.Room
import com.mine.minechat.core.domain.repository.EmbeddingRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.RerankRepository
import com.mine.minechat.core.knowledge.db.KnowledgeDatabase
import com.mine.minechat.core.knowledge.entity.KnowledgeBaseEntity
import com.mine.minechat.core.model.KnowledgeDocumentStatus
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class KnowledgeDocumentLifecycleTest {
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

    private fun repository(embed: suspend (List<String>) -> List<FloatArray>) = KnowledgeIndexRepositoryImpl(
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
