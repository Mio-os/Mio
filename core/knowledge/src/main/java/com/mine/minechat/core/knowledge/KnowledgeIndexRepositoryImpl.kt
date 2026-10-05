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
import java.util.concurrent.atomic.AtomicLong

/**
 * 知识库索引实现（方案 v3.1 §7 两条管线）：
 * 入库 = 抽取 → 切块落库（embedding=null）→ 分批 embed（≤64/批，成功一批写一批）→ READY / FAILED；
 * 检索 = embed(query)（**带缓存**）→ kbId+model/dim 过滤（**在 SQL 内**）→ 只载 id+向量 → 暴力余弦
 * （Dispatchers.Default，查询范数预计算）→ 阈值 → 粗排 topK×4 → 可选 /rerank 精排（失败降级纯向量结果）
 * → 只为「可能进结果集」的块取正文 → topK；返回命中 + 诊断统计。
 * 入库失败让文档停在 FAILED + failReason；检索的查询向量化失败**抛可读异常**（工具层
 * runCatching 接住转错误文本），空表带统计区分陈旧/低阈值——聊天链路零异常（R1 红线）。
 *
 * 2026-09-25（性能债务 #9）：检索侧的读法从「整行 SELECT * 全量载入 + 内存过滤 + 全候选正文」改为
 * 「投影两列 + SQL 内过滤 + 正文只取命中」；数学侧加查询范数预计算。**结果集逐行等价**（对拍台
 * `design/docs/性能/对拍/rag_candidate_oracle.py`），**零 schema 变更**（该库 destructive 重建的代价是
 * 用户已付费的向量全丢，故不给 model/dim 加索引，见 `KnowledgeChunkDao.getCandidateVectors` KDoc）。
 * **不做 ANN / 向量索引结构**：零 native 依赖是方案 §7.2 的既定取舍，且实测瓶颈不在暴力余弦（单库块数
 * 千级、几十毫秒），而在「每次检索那次嵌入往返」——那正是本次用 [QueryVectorCache] 削掉的部分。
 */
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

    /**
     * 查询向量缓存（性能债务 #9）：一次检索要**先调嵌入接口**才谈得上本地打分，同一问句重复检索
     * （模型连问两次 / 用户重试 / 同轮多库各搜一遍）不该重复付那次往返。键与判据见 [QueryVectorCache]。
     */
    private val queryVectors = QueryVectorCache()

    // ── 入库管线（§7.1） ────────────────────────────────────────────────

    override suspend fun importFile(kbId: String, fileName: String, mime: String, bytes: ByteArray) {
        val now = System.currentTimeMillis()
        val docId = "rd${now}_${SEQ.incrementAndGet()}"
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
                    id = "rc${now}_${SEQ.incrementAndGet()}", docId = docId, kbId = kbId, text = t, createdAt = now + i,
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

    /** 向量化某文档的块：pendingOnly=true 只补缺失向量（重试），false 全量重算（重建）。失败置 FAILED，成功置 READY。 */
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

    /** 分批调 /embeddings（≤64/批）并逐批回填向量+model+dim（中途失败已回填的保留）。 */
    private suspend fun embedBatches(
        chunks: List<KnowledgeChunkEntity>,
        kb: KnowledgeBase,
        model: ModelInfo,
        provider: Provider,
    ) {
        chunks.chunked(BATCH_SIZE).forEach { batch ->
            // /embeddings 请求体用 wire 名；chunk.model 陈旧标记存库主键（与 kb.embeddingModelId 同键比对）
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
        // 未配嵌入模型：全库重建无意义，直接返回（UI 侧配置校验先行拦下）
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
        // 陈旧 = model/dim 与当前配置不一致；维度未配置时以库内首块实际 dim 为基准（模型原生维度）
        val sample = chunkDao.firstEmbedded(kbId) ?: return 0
        val dim = kb.dimensions ?: sample.dim ?: return 0
        return chunkDao.countStale(kbId, kb.embeddingModelId, dim)
    }

    // ── 检索管线（§7.2） ────────────────────────────────────────────────

    override suspend fun search(kbId: String, query: String): KnowledgeSearchResult {
        if (query.isBlank()) return KnowledgeSearchResult()
        val kb = kbDao.getById(kbId)?.toDomain() ?: return KnowledgeSearchResult()
        if (kb.embeddingModelId.isBlank()) return KnowledgeSearchResult()
        // 不吞异常：查询向量化失败向上抛（工具层 runCatching 转可读错误文本，聊天链路零异常 R1）
        return doSearch(kb, query.trim())
    }

    private suspend fun doSearch(kb: KnowledgeBase, query: String): KnowledgeSearchResult {
        val (model, provider) = resolveEmbedding(kb)
        val queryVector = queryVector(kb, provider, model, query)
        val embeddedCount = chunkDao.countEmbedded(kb.id)
        // 候选 = 本库已向量且 model/dim 与当前配置一致的块（陈旧块跳过，方案 §6.4）；过滤已下推到 SQL（债务 #9）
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
            // 空表带诊断统计返回（工具层区分：无已向量块 / 全部陈旧 / 全部低于阈值）
            return KnowledgeSearchResult(embeddedCount = embeddedCount, candidateCount = candidates.size, bestScore = best)
        }
        val coarse = passed.topKByScore(kb.topK * COARSE_FACTOR)
        // 正文只为「可能进结果集」的块取一次（债务 #9）：精排开 ⇒ 粗排池（topK×4，精排请求体本就需要正文）；
        // 关 ⇒ 终选 topK。命中文字由这份映射取出 ⇒ 全候选正文不再随打分载入。
        val rerankOn = kb.rerankModelId.isNotBlank()
        val pool = if (rerankOn) coarse else coarse.topKByScore(kb.topK)
        val texts = textsById(pool.map { it.first })
        val ranked = if (rerankOn) rerankOrDegrade(kb, query, coarse, texts) else pool
        val docNames = docDao.getByKb(kb.id).associate { it.id to it.name }
        return KnowledgeSearchResult(
            // 取不到正文 = 该块在检索过程中被删（并发）⇒ 不返回它（宁少一条，不返回已删内容）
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

    /**
     * 查询向量（带进程内缓存，性能债务 #9）：同一问句重复检索 / 重试不再重复打嵌入接口
     * （一次往返几百毫秒 + 计费）。键与判据见 [QueryVectorCache]。
     */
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

    /** 按 id 取正文：分块规避 SQLite 变量上限（UI 侧 topK ≤ 20 ⇒ 池 ≤ 80，分块只为防库内异常值把查询撑爆）。 */
    private suspend fun textsById(ids: List<String>): Map<String, ChunkTextRow> =
        ids.chunked(MAX_SQL_VARS).flatMap { chunkDao.getTextsByIds(it) }.associateBy { it.id }

    /**
     * 可选精排：/rerank 重排粗排候选；任何失败降级为纯向量 topK（精排是增强，不是依赖）。
     * [texts] = 粗排候选正文（精排请求体需要；由调用方一次取好，避免二次读库）；下标回映射锚在**送出的那份**上。
     */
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

    // ── 公共小件 ────────────────────────────────────────────────────────

    /** 库配置 → (嵌入模型, 提供商)：任一环节缺失抛可读异常（转文档 failReason / 工具错误文案）。 */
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
        /** /embeddings input 批量上限（方案 §7.1）。 */
        private const val BATCH_SIZE = 64

        /** 粗排候选倍数：topK×4 进精排（方案 §11.2）。 */
        private const val COARSE_FACTOR = 4

        /** `IN (…)` 单次变量上限（SQLite 编译期默认 999，取 900 留余量）；正文按此分块取。 */
        private const val MAX_SQL_VARS = 900

        /** id 序号发生器（同毫秒多文档/多块不撞 id）。 */
        private val SEQ = AtomicLong(0)
    }
}
