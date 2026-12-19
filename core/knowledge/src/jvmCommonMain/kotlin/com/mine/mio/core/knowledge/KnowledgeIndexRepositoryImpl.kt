package com.mine.mio.core.knowledge

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.repository.EmbeddingInputType
import com.mine.mio.core.domain.repository.EmbeddingRepository
import com.mine.mio.core.domain.repository.KnowledgeDocumentSource
import com.mine.mio.core.domain.repository.KnowledgeIndexRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.RerankRepository
import com.mine.mio.core.knowledge.chunk.Chunker
import com.mine.mio.core.knowledge.chunk.DocParser
import com.mine.mio.core.knowledge.dao.ChunkTextRow
import com.mine.mio.core.knowledge.db.KnowledgeDatabase
import com.mine.mio.core.knowledge.entity.KnowledgeChunkEntity
import com.mine.mio.core.knowledge.entity.KnowledgeDocumentEntity
import com.mine.mio.core.knowledge.entity.KnowledgeDocumentSourcePartEntity
import com.mine.mio.core.knowledge.search.EmbeddingCodec
import com.mine.mio.core.knowledge.search.HybridFusion
import com.mine.mio.core.knowledge.search.KnowledgeFtsIndex
import com.mine.mio.core.knowledge.search.QueryVectorCache
import com.mine.mio.core.knowledge.search.VectorCandidateSearch
import com.mine.mio.core.knowledge.search.ann.AnnIndexStore
import com.mine.mio.core.knowledge.search.ann.VectorBucket
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.KnowledgeDocument
import com.mine.mio.core.model.KnowledgeDocumentStatus
import com.mine.mio.core.model.KnowledgeSearchHit
import com.mine.mio.core.model.KnowledgeSearchResult
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.UUID

// 知识库索引实现：入库 = 抽取→切块落库→分批 embed→READY/FAILED；检索 = embed(query 带缓存)→SQL 内
// 过滤候选→分批精确扫描或 ANN 召回后精确打分→阈值→可选 /rerank→topK。
// 聊天链路零异常：检索的查询向量化失败向上抛，由工具层接住转错误文本。
internal class KnowledgeIndexRepositoryImpl(
    private val db: KnowledgeDatabase,
    private val embeddingRepo: EmbeddingRepository,
    private val rerankRepo: RerankRepository,
    private val modelRepo: ModelRepository,
    private val providerRepo: ProviderRepository,
    private val ann: AnnIndexStore? = null,
) : KnowledgeIndexRepository {
    private val kbDao = db.knowledgeBaseDao()
    private val docDao = db.knowledgeDocumentDao()
    private val chunkDao = db.knowledgeChunkDao()
    private val vectorSearch = VectorCandidateSearch(db, ann)

    override fun documents(kbId: String): Flow<List<KnowledgeDocument>> =
        docDao.observeByKb(kbId).map { list -> list.map { it.toDomain() } }

    // 查询向量缓存：同一问句重复检索不再重复打嵌入接口。
    private val queryVectors = QueryVectorCache()

    // ── 入库管线 ─────────────────────────────────────────────────────

    override suspend fun readDocumentSource(docId: String): KnowledgeDocumentSource? {
        val (name, parts) = db.useWriterConnection<Pair<String, List<ByteArray>>?> { tx ->
            tx.immediateTransaction {
                val doc = docDao.getById(docId) ?: return@immediateTransaction null
                doc.name to docDao.readSource(docId)
            }
        } ?: return null
        return withContext(Dispatchers.Default) {
            val bytes = ByteArray(parts.sumOf { it.size })
            var offset = 0
            for (part in parts) {
                part.copyInto(bytes, offset)
                offset += part.size
            }
            KnowledgeDocumentSource(name, DocParser.decode(bytes))
        }
    }

    override suspend fun renameDocument(docId: String, name: String) {
        docDao.rename(docId, name)
    }

    override suspend fun importFile(kbId: String, fileName: String, mime: String, bytes: ByteArray) {
        withContext(Dispatchers.Default) {
            val now = System.currentTimeMillis()
            val docId = UUID.randomUUID().toString()
            val parsed = runCatching { DocParser.parse(mime, bytes) }
            val text = parsed.getOrNull()
            val chunks = text?.let { Chunker.chunk(it) }.orEmpty()
            val parts = bytes.indices.step(SOURCE_PART_BYTES).mapIndexed { part, start ->
                val end = start + minOf(SOURCE_PART_BYTES, bytes.size - start)
                KnowledgeDocumentSourcePartEntity(docId, part, bytes.copyOfRange(start, end))
            }
            val failure = parsed.exceptionOrNull()
            val imported = db.useWriterConnection { tx ->
                tx.immediateTransaction {
                    if (kbDao.getById(kbId) == null) return@immediateTransaction false
                    docDao.insert(
                        KnowledgeDocumentEntity(
                            id = docId, kbId = kbId, name = fileName, mime = mime,
                            charCount = text?.length ?: 0, chunkCount = chunks.size, createdAt = now,
                            status = if (failure == null) KnowledgeDocumentStatus.PENDING.name else KnowledgeDocumentStatus.FAILED.name,
                            failReason = failure?.message.orEmpty(),
                        )
                    )
                    docDao.insertSource(parts)
                    chunkDao.insertAll(
                        chunks.mapIndexed { i, chunk ->
                            KnowledgeChunkEntity(
                                id = UUID.randomUUID().toString(), docId = docId, kbId = kbId, text = chunk, createdAt = now + i,
                            )
                        }
                    )
                    true
                }
            }
            if (imported && failure == null) embedDocument(kbId, docId)
        }
    }

    override suspend fun retryDocument(docId: String) {
        val doc = docDao.getById(docId) ?: return
        if (doc.chunkCount > 0) embedDocument(doc.kbId, docId)
    }

    override suspend fun deleteDocument(docId: String) {
        val kbId = docDao.getById(docId)?.kbId ?: return
        mutateVectors(kbId) { docDao.delete(docId) }
    }

    private suspend fun mutateVectors(kbId: String, write: suspend () -> Unit) {
        if (ann == null) write() else ann.mutate(kbId, write)
    }

    private suspend fun embedDocument(kbId: String, docId: String) {
        indexDocument(docId, pendingOnly = true) { chunks ->
            val kb = kbDao.getById(kbId)?.toDomain() ?: error("知识库不存在")
            val (model, provider) = resolveEmbedding(kb)
            embedBatches(chunks, kb, model, provider)
        }
    }

    // 状态与向量只更新现存行。删除期间返回的网络结果无法重新插入文档。
    private suspend fun indexDocument(
        docId: String,
        pendingOnly: Boolean,
        embed: suspend (List<KnowledgeChunkEntity>) -> Unit,
    ) {
        if (docDao.updateStatus(docId, KnowledgeDocumentStatus.INDEXING.name) == 0) return
        try {
            val chunks = if (pendingOnly) chunkDao.getPendingByDoc(docId) else chunkDao.getByDoc(docId)
            embed(chunks)
            docDao.updateStatus(docId, KnowledgeDocumentStatus.READY.name)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            docDao.updateStatus(docId, KnowledgeDocumentStatus.FAILED.name, error.message ?: "索引失败")
        }
    }

    // 分批调 /embeddings（≤64/批）并逐批回填向量+model+dim。
    private suspend fun embedBatches(
        chunks: List<KnowledgeChunkEntity>,
        kb: KnowledgeBase,
        model: ModelInfo,
        provider: Provider,
    ) {
        chunks.chunked(BATCH_SIZE).forEach { batch ->
            // /embeddings 请求体用 wire 名；chunk.model 存库主键用于陈旧比对。
            val vectors = embeddingRepo.embed(provider, model.wireId, batch.map { it.text }, kb.dimensions, EmbeddingInputType.PASSAGE)
            if (vectors.size != batch.size) error("嵌入返回向量数(${vectors.size})与文本数(${batch.size})不符")
            mutateVectors(kb.id) {
                db.useWriterConnection { tx ->
                    tx.immediateTransaction {
                        batch.forEachIndexed { i, chunk ->
                            val v = vectors[i]
                            chunkDao.updateEmbedding(chunk.id, EmbeddingCodec.encode(v), model.id, v.size)
                        }
                    }
                }
            }
        }
    }

    override suspend fun rebuild(kbId: String) {
        val kb = kbDao.getById(kbId)?.toDomain() ?: return
        // 未配嵌入模型：全库重建无意义，直接返回。
        val (model, provider) = runSuspendCatching { resolveEmbedding(kb) }
            .onFailure { MineLog.w(TAG, "跳过知识库重建（嵌入配置不可用）：kbId=$kbId", it) }
            .getOrElse { return }
        for (doc in docDao.getByKb(kbId)) {
            if (doc.chunkCount == 0) continue
            indexDocument(doc.id, pendingOnly = false) { chunks -> embedBatches(chunks, kb, model, provider) }
        }
    }

    override suspend fun staleCount(kbId: String): Int {
        val kb = kbDao.getById(kbId)?.toDomain() ?: return 0
        if (kb.embeddingModelId.isBlank()) return 0
        // 陈旧 = model/dim 与当前配置不一致；维度未配置时以库内首块实际 dim 为基准。
        val sample = chunkDao.firstEmbedded(kbId) ?: return 0
        val dim = kb.dimensions ?: sample.dim ?: return 0
        return chunkDao.countStale(kbId, kb.embeddingModelId, dim)
    }

    // ── 检索管线 ─────────────────────────────────────────────────────

    override suspend fun search(kbId: String, query: String): KnowledgeSearchResult {
        if (query.isBlank()) return KnowledgeSearchResult()
        val kb = kbDao.getById(kbId)?.toDomain() ?: return KnowledgeSearchResult()
        if (kb.embeddingModelId.isBlank()) return KnowledgeSearchResult()
        // 不吞异常：查询向量化失败向上抛，由工具层转可读错误文本。
        return doSearch(kb, query.trim())
    }

    private suspend fun doSearch(kb: KnowledgeBase, query: String): KnowledgeSearchResult {
        val (model, provider) = resolveEmbedding(kb)
        val queryVector = queryVector(kb, provider, model, query)
        val embeddedCount = chunkDao.countEmbedded(kb.id)
        val bucket = VectorBucket(kb.id, model.id, queryVector.size)
        val coarseLimit = kb.topK * COARSE_FACTOR
        val rankedVectors = vectorSearch.rank(bucket, queryVector, coarseLimit, kb.threshold)
        val lexical = KnowledgeFtsIndex.search(db, kb.id, query, coarseLimit)
        val coarse = HybridFusion.fuse(rankedVectors.candidates, lexical, coarseLimit, kb.threshold)
        if (coarse.isEmpty()) {
            return KnowledgeSearchResult(
                embeddedCount = embeddedCount,
                candidateCount = rankedVectors.count,
                bestScore = rankedVectors.bestScore,
            )
        }
        // 正文只为可能进结果集的块取一次：精排开 ⇒ 粗排池；关 ⇒ 终选 topK。
        val rerankOn = kb.rerankModelId.isNotBlank()
        val pool = if (rerankOn) coarse else coarse.take(kb.topK)
        val texts = textsById(pool.map { it.first })
        val ranked = if (rerankOn) rerankOrDegrade(kb, query, coarse, texts) else pool
        val docNames = docDao.getByKb(kb.id).associate { it.id to it.name }
        return KnowledgeSearchResult(
            // 取不到正文 = 该块在检索中被并发删除 ⇒ 不返回它。
            hits = ranked.mapNotNull { (id, score) ->
                val chunk = texts[id] ?: return@mapNotNull null
                val name = docNames[chunk.docId] ?: return@mapNotNull null
                KnowledgeSearchHit(chunkId = chunk.id, docName = name, text = chunk.text, score = score)
            },
            embeddedCount = embeddedCount,
            candidateCount = rankedVectors.count,
            bestScore = rankedVectors.bestScore,
        )
    }

    // 查询向量（带进程内缓存）：同一问句重复检索不再重复打嵌入接口。
    private suspend fun queryVector(
        kb: KnowledgeBase,
        provider: Provider,
        model: ModelInfo,
        query: String,
    ): FloatArray {
        val key = listOf(kb.id, provider.id, model.wireId, kb.dimensions?.toString().orEmpty(), query).joinToString("|")
        queryVectors.get(key)?.let { return it }
        val vector = embeddingRepo.embed(provider, model.wireId, listOf(query), kb.dimensions, EmbeddingInputType.QUERY)
            .firstOrNull() ?: error("嵌入服务未返回查询向量")
        queryVectors.put(key, vector)
        return vector
    }

    // 按 id 取正文：分块规避 SQLite 变量上限。
    private suspend fun textsById(ids: List<String>): Map<String, ChunkTextRow> =
        ids.chunked(MAX_SQL_VARS).flatMap { chunkDao.getTextsByIds(it) }.associateBy { it.id }

    // 可选精排：/rerank 重排粗排候选；任何失败降级为纯向量 topK。texts = 粗排候选正文（请求体需要）。
    private suspend fun rerankOrDegrade(
        kb: KnowledgeBase,
        query: String,
        coarse: List<Pair<String, Float>>,
        texts: Map<String, ChunkTextRow>,
    ): List<Pair<String, Float>> = runSuspendCatching {
        val model = modelRepo.getById(kb.rerankModelId) ?: error("排序模型不存在")
        val provider = providerRepo.getById(model.providerId) ?: error("排序模型的提供商不存在")
        val sendable = coarse.filter { texts.containsKey(it.first) }
        rerankRepo.rerank(provider, model.wireId, query, sendable.map { texts.getValue(it.first).text }, kb.topK)
            .mapNotNull { hit -> sendable.getOrNull(hit.index)?.let { it.first to hit.relevanceScore } }
            .ifEmpty { coarse.take(kb.topK) }
    }.onFailure {
        MineLog.w(TAG, "知识库精排失败，降级为粗排结果：kbId=${kb.id}", it)
    }.getOrElse { coarse.take(kb.topK) }

    // ── 公共小件 ─────────────────────────────────────────────────────
    private suspend fun resolveEmbedding(kb: KnowledgeBase): Pair<ModelInfo, Provider> {
        if (kb.embeddingModelId.isBlank()) error("知识库未配置嵌入模型")
        val model = modelRepo.getById(kb.embeddingModelId) ?: error("嵌入模型不存在（可能已删除），请在知识库配置中重选")
        val provider = providerRepo.getById(model.providerId) ?: error("嵌入模型的提供商「${model.providerName}」不存在")
        return model to provider
    }

    companion object {
        private const val TAG = "KnowledgeIndexRepo"
        private const val SOURCE_PART_BYTES = 64 * 1024
        private const val BATCH_SIZE = 64
        private const val COARSE_FACTOR = 4
        private const val MAX_SQL_VARS = 900
    }
}
