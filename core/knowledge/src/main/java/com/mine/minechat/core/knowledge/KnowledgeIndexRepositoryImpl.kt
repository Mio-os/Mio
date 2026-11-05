package com.mine.minechat.core.knowledge

import com.mine.minechat.core.domain.repository.EmbeddingRepository
import com.mine.minechat.core.domain.repository.KnowledgeIndexRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.RerankRepository
import com.mine.minechat.core.knowledge.chunk.Chunker
import com.mine.minechat.core.knowledge.chunk.DocParser
import com.mine.minechat.core.knowledge.dao.ChunkTextRow
import com.mine.minechat.core.knowledge.dao.KnowledgeBaseDao
import com.mine.minechat.core.knowledge.dao.KnowledgeChunkDao
import com.mine.minechat.core.knowledge.dao.KnowledgeDocumentDao
import com.mine.minechat.core.knowledge.entity.KnowledgeChunkEntity
import com.mine.minechat.core.knowledge.entity.KnowledgeDocumentEntity
import com.mine.minechat.core.knowledge.search.Cosine
import com.mine.minechat.core.knowledge.search.EmbeddingCodec
import com.mine.minechat.core.knowledge.search.QueryVectorCache
import com.mine.minechat.core.knowledge.search.topKByScore
import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.core.model.KnowledgeDocument
import com.mine.minechat.core.model.KnowledgeDocumentStatus
import com.mine.minechat.core.model.KnowledgeSearchHit
import com.mine.minechat.core.model.KnowledgeSearchResult
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Provider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.UUID

// 知识库索引实现：入库 = 抽取→切块落库→分批 embed→READY/FAILED；检索 = embed(query 带缓存)→SQL 内
// 过滤候选→暴力余弦→阈值→粗排→可选 /rerank 精排（失败降级）→topK，返回命中 + 诊断统计。
// 聊天链路零异常：检索的查询向量化失败向上抛，由工具层接住转错误文本。
class KnowledgeIndexRepositoryImpl(
    private val kbDao: KnowledgeBaseDao,
    private val docDao: KnowledgeDocumentDao,
    private val chunkDao: KnowledgeChunkDao,
    private val embeddingRepo: EmbeddingRepository,
    private val rerankRepo: RerankRepository,
    private val modelRepo: ModelRepository,
    private val providerRepo: ProviderRepository,
) : KnowledgeIndexRepository {

    override fun documents(kbId: String): Flow<List<KnowledgeDocument>> =
        docDao.observeByKb(kbId).map { list -> list.map { it.toDomain() } }

    // 查询向量缓存：同一问句重复检索不再重复打嵌入接口。
    private val queryVectors = QueryVectorCache()

    // ── 入库管线 ─────────────────────────────────────────────────────

    override suspend fun importFile(kbId: String, fileName: String, mime: String, bytes: ByteArray) {
        val now = System.currentTimeMillis()
        val docId = UUID.randomUUID().toString()
        docDao.upsert(
            KnowledgeDocumentEntity(id = docId, kbId = kbId, name = fileName, mime = mime, createdAt = now)
        )
        val text = runCatching { DocParser.parse(mime, bytes) }
            .getOrElse { return markFailed(docId, it.message) }
        val chunks = Chunker.chunk(text)
        if (chunks.isEmpty()) return markFailed(docId, "文件内容为空")
        chunkDao.insertAll(
            chunks.mapIndexed { i, t ->
                KnowledgeChunkEntity(
                    id = UUID.randomUUID().toString(), docId = docId, kbId = kbId, text = t, createdAt = now + i,
                )
            }
        )
        embedDocument(kbId, docId, charCount = text.length, pendingOnly = true)
    }

    override suspend fun retryDocument(docId: String) {
        val doc = docDao.getById(docId) ?: return
        embedDocument(doc.kbId, docId, charCount = doc.charCount, pendingOnly = true)
    }

    override suspend fun deleteDocument(docId: String) {
        chunkDao.deleteByDoc(docId)
        docDao.delete(docId)
    }

    // 向量化某文档的块：pendingOnly=true 只补缺失向量（重试），false 全量重算（重建）。
    private suspend fun embedDocument(kbId: String, docId: String, charCount: Int, pendingOnly: Boolean) {
        val doc = docDao.getById(docId) ?: return
        docDao.upsert(doc.copy(status = KnowledgeDocumentStatus.INDEXING.name, failReason = ""))
        val kb = kbDao.getById(kbId)
        if (kb == null) return markFailed(docId, "知识库不存在")
        val chunks = if (pendingOnly) chunkDao.getPendingByDoc(docId) else chunkDao.getByDoc(docId)
        val result = runCatching {
            val (model, provider) = resolveEmbedding(kb.toDomain())
            embedBatches(chunks, kb.toDomain(), model, provider)
        }
        result.onSuccess {
            docDao.upsert(
                doc.copy(
                    charCount = charCount,
                    chunkCount = chunkDao.countByDoc(docId),
                    status = KnowledgeDocumentStatus.READY.name,
                    failReason = "",
                )
            )
        }.onFailure { markFailed(docId, it.message) }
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
            val vectors = embeddingRepo.embed(provider, model.wireId, batch.map { it.text }, kb.dimensions)
            if (vectors.size != batch.size) error("嵌入返回向量数(${vectors.size})与文本数(${batch.size})不符")
            batch.forEachIndexed { i, chunk ->
                val v = vectors[i]
                chunkDao.updateEmbedding(chunk.id, EmbeddingCodec.encode(v), model.id, v.size)
            }
        }
    }

    override suspend fun rebuild(kbId: String) {
        val kb = kbDao.getById(kbId)?.toDomain() ?: return
        // 未配嵌入模型：全库重建无意义，直接返回。
        val (model, provider) = runCatching { resolveEmbedding(kb) }.getOrElse { return }
        for (doc in docDao.getByKb(kbId)) {
            docDao.upsert(doc.copy(status = KnowledgeDocumentStatus.INDEXING.name, failReason = ""))
            runCatching { embedBatches(chunkDao.getByDoc(doc.id), kb, model, provider) }
                .onSuccess {
                    docDao.upsert(
                        doc.copy(
                            chunkCount = chunkDao.countByDoc(doc.id),
                            status = KnowledgeDocumentStatus.READY.name,
                            failReason = "",
                        )
                    )
                }
                .onFailure { markFailed(doc.id, it.message) }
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
        // 候选 = 本库已向量且 model/dim 与当前配置一致的块（过滤已下推到 SQL）。
        val candidates = chunkDao.getCandidateVectors(kb.id, model.id, queryVector.size)
        val queryNorm = Cosine.norm(queryVector)
        val scored = withContext(Dispatchers.Default) {
            candidates.mapNotNull { row ->
                val bytes = row.embedding ?: return@mapNotNull null
                row.id to Cosine.similarityPrepared(queryVector, queryNorm, EmbeddingCodec.decode(bytes))
            }
        }
        val best = scored.maxOfOrNull { it.second }
        val passed = scored.filter { it.second >= kb.threshold }
        if (passed.isEmpty()) {
            // 空表带诊断统计返回（区分：无已向量块 / 全部陈旧 / 全部低于阈值）。
            return KnowledgeSearchResult(embeddedCount = embeddedCount, candidateCount = candidates.size, bestScore = best)
        }
        val coarse = passed.topKByScore(kb.topK * COARSE_FACTOR)
        // 正文只为可能进结果集的块取一次：精排开 ⇒ 粗排池；关 ⇒ 终选 topK。
        val rerankOn = kb.rerankModelId.isNotBlank()
        val pool = if (rerankOn) coarse else coarse.topKByScore(kb.topK)
        val texts = textsById(pool.map { it.first })
        val ranked = if (rerankOn) rerankOrDegrade(kb, query, coarse, texts) else pool
        val docNames = docDao.getByKb(kb.id).associate { it.id to it.name }
        return KnowledgeSearchResult(
            // 取不到正文 = 该块在检索中被并发删除 ⇒ 不返回它。
            hits = ranked.mapNotNull { (id, score) ->
                texts[id]?.let {
                    KnowledgeSearchHit(chunkId = it.id, docName = docNames[it.docId].orEmpty(), text = it.text, score = score)
                }
            },
            embeddedCount = embeddedCount,
            candidateCount = candidates.size,
            bestScore = best,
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
        val vector = embeddingRepo.embed(provider, model.wireId, listOf(query), kb.dimensions)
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
    ): List<Pair<String, Float>> = runCatching {
        val model = modelRepo.getById(kb.rerankModelId) ?: error("排序模型不存在")
        val provider = providerRepo.getById(model.providerId) ?: error("排序模型的提供商不存在")
        val sendable = coarse.filter { texts.containsKey(it.first) }
        rerankRepo.rerank(provider, model.wireId, query, sendable.map { texts.getValue(it.first).text }, kb.topK)
            .mapNotNull { hit -> sendable.getOrNull(hit.index)?.let { it.first to hit.relevanceScore } }
            .ifEmpty { coarse.topKByScore(kb.topK) }
    }.getOrElse { coarse.topKByScore(kb.topK) }

    // ── 公共小件 ─────────────────────────────────────────────────────

    // 库配置 → (嵌入模型, 提供商)：任一环节缺失抛可读异常。
    private suspend fun resolveEmbedding(kb: KnowledgeBase): Pair<ModelInfo, Provider> {
        if (kb.embeddingModelId.isBlank()) error("知识库未配置嵌入模型")
        val model = modelRepo.getById(kb.embeddingModelId) ?: error("嵌入模型不存在（可能已删除），请在知识库配置中重选")
        val provider = providerRepo.getById(model.providerId) ?: error("嵌入模型的提供商「${model.providerName}」不存在")
        return model to provider
    }

    private suspend fun markFailed(docId: String, reason: String?) {
        docDao.getById(docId)?.let {
            docDao.upsert(it.copy(status = KnowledgeDocumentStatus.FAILED.name, failReason = reason ?: "索引失败"))
        }
    }

    companion object {
        // /embeddings input 批量上限。
        private const val BATCH_SIZE = 64

        // 粗排候选倍数：topK×4 进精排。
        private const val COARSE_FACTOR = 4

        // IN (…) 单次变量上限（SQLite 默认 999，取 900 留余量）。
        private const val MAX_SQL_VARS = 900
    }
}
