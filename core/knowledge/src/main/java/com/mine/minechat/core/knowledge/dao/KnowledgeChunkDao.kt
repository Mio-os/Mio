package com.mine.minechat.core.knowledge.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.mine.minechat.core.knowledge.entity.KnowledgeChunkEntity

/** 知识块 DAO：导入写块 / 分批回填向量 / 检索候选读取 / 陈旧块统计（方案 §6.3、§7.1）。 */
@Dao
interface KnowledgeChunkDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(chunks: List<KnowledgeChunkEntity>)

    /** 某文档全部块（按入库序；重建时文本从此读出，chunk.text = 全文来源）。 */
    @Query("SELECT * FROM knowledge_chunk WHERE doc_id = :docId ORDER BY created_at")
    suspend fun getByDoc(docId: String): List<KnowledgeChunkEntity>

    /** 某文档待向量化块（重试 = 只补缺失向量）。 */
    @Query("SELECT * FROM knowledge_chunk WHERE doc_id = :docId AND embedding IS NULL")
    suspend fun getPendingByDoc(docId: String): List<KnowledgeChunkEntity>

    /**
     * 检索候选**投影**读取（性能债务 #9，2026-09-25）：只取 id + 向量，并把「已向量 + 模型/维度与当前配置
     * 一致」下推到 SQL。
     *
     * 改动前是 `SELECT *` 读整行 + 内存里 `filter { model/dim }`：陈旧块与不匹配维度的块的向量 BLOB
     * 白读白拷一遍；**更贵的是正文** —— `text` 对**全部候选**都载入，而它只有最终命中的几条才用得上
     * （见 [getTextsByIds]）。候选规模 = 单库块数（成千上万），每条正文可达数 KB。
     *
     * 语义与旧内存过滤**逐行等价**：`model = :model`（NULL 比较不成立）对 Kotlin `it.model == model`（null 不
     * 等于非空）同真同假；`embedding IS NOT NULL` 是防守（[updateEmbedding] 三个字段同写，不会有「有向量但
     * 无 model」的行）。对拍见 `design/docs/性能/对拍/rag_candidate_oracle.py`。
     *
     * ⚠ **不给 model/dim 加索引**：那会改 schema ⇒ 触发 `knowledge.db` 的 destructive 重建（本库有意为之，
     * 但重建 = 用户已导入文档与**已付费的向量**全丢，要重新入库重新计费）。收益（省一次行内过滤）远不值这个价。
     */
    @Query(
        "SELECT id, embedding FROM knowledge_chunk WHERE kb_id = :kbId " +
            "AND embedding IS NOT NULL AND model = :model AND dim = :dim"
    )
    suspend fun getCandidateVectors(kbId: String, model: String, dim: Int): List<ChunkVectorRow>

    /** 某库已向量块数（检索诊断统计；只数行、不载 BLOB——旧版是数内存里那份全量列表的 size）。 */
    @Query("SELECT COUNT(*) FROM knowledge_chunk WHERE kb_id = :kbId AND embedding IS NOT NULL")
    suspend fun countEmbedded(kbId: String): Int

    /** 命中块正文投影（只取最终命中/进精排的那几条）。调用方须自行分块 ≤900 个 id（SQLite 变量上限）。 */
    @Query("SELECT id, doc_id AS docId, text FROM knowledge_chunk WHERE id IN (:ids)")
    suspend fun getTextsByIds(ids: List<String>): List<ChunkTextRow>

    /** 某库任一已向量块（陈旧统计取实际 dim 基准用，LIMIT 1 不拖全量 BLOB）。 */
    @Query("SELECT * FROM knowledge_chunk WHERE kb_id = :kbId AND embedding IS NOT NULL LIMIT 1")
    suspend fun firstEmbedded(kbId: String): KnowledgeChunkEntity?

    /** 回填向量（成功一批写一批，中途失败已回填的保留）。 */
    @Query("UPDATE knowledge_chunk SET embedding = :embedding, model = :model, dim = :dim WHERE id = :id")
    suspend fun updateEmbedding(id: String, embedding: ByteArray, model: String, dim: Int)

    @Query("SELECT COUNT(*) FROM knowledge_chunk WHERE doc_id = :docId")
    suspend fun countByDoc(docId: String): Int

    /** 陈旧块数：已向量但 model/dim 与库当前配置不一致（`IS NOT` 兼容 null 语义）。 */
    @Query(
        "SELECT COUNT(*) FROM knowledge_chunk WHERE kb_id = :kbId AND embedding IS NOT NULL " +
            "AND (model IS NOT :model OR dim IS NOT :dim)"
    )
    suspend fun countStale(kbId: String, model: String, dim: Int): Int

    @Query("DELETE FROM knowledge_chunk WHERE doc_id = :docId")
    suspend fun deleteByDoc(docId: String)
}

/**
 * 检索候选投影行（[KnowledgeChunkDao.getCandidateVectors] 的投影，性能债务 #9）：只带打分需要的两列。
 * 非 data class：投影只在 `mapNotNull` 里逐行读、不进集合、不做判等（`ByteArray` 进 data class 还会招来
 * 编译器告警，实体那边为此手写了 equals/hashCode）。
 */
class ChunkVectorRow(
    val id: String,
    val embedding: ByteArray?,
)

/** 命中块正文投影行（[KnowledgeChunkDao.getTextsByIds]）；`AS docId` 别名逐字对齐字段名（Room 投影惯例）。 */
class ChunkTextRow(
    val id: String,
    val docId: String,
    val text: String,
)
