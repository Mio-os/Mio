package com.mine.minechat.core.knowledge.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.mine.minechat.core.knowledge.entity.KnowledgeChunkEntity

// 知识块 DAO：导入写块 / 分批回填向量 / 检索候选读取 / 陈旧块统计。
@Dao
interface KnowledgeChunkDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(chunks: List<KnowledgeChunkEntity>)

    // 某文档全部块（按入库序；重建时文本从此读出）。
    @Query("SELECT * FROM knowledge_chunk WHERE doc_id = :docId ORDER BY created_at")
    suspend fun getByDoc(docId: String): List<KnowledgeChunkEntity>

    // 某文档待向量化块（重试 = 只补缺失向量）。
    @Query("SELECT * FROM knowledge_chunk WHERE doc_id = :docId AND embedding IS NULL")
    suspend fun getPendingByDoc(docId: String): List<KnowledgeChunkEntity>

    @Query("SELECT COUNT(*) FROM knowledge_chunk WHERE " + CANDIDATE_FILTER)
    suspend fun countCandidates(kbId: String, model: String, dim: Int): Int

    @Query(
        "SELECT rowid AS rowId, id, embedding FROM knowledge_chunk WHERE " +
            CANDIDATE_FILTER + " AND rowid > :after ORDER BY rowid LIMIT :limit"
    )
    suspend fun getCandidatePage(kbId: String, model: String, dim: Int, after: Long, limit: Int): List<ChunkVectorRow>

    @Query(
        "SELECT rowid AS rowId, id, embedding FROM knowledge_chunk WHERE " +
            CANDIDATE_FILTER + " AND rowid IN (:rowIds)"
    )
    suspend fun getCandidatesByRowId(kbId: String, model: String, dim: Int, rowIds: LongArray): List<ChunkVectorRow>

    // 某库已向量块数（检索诊断统计，只数行不载 BLOB）。
    @Query("SELECT COUNT(*) FROM knowledge_chunk WHERE kb_id = :kbId AND embedding IS NOT NULL")
    suspend fun countEmbedded(kbId: String): Int

    // 命中块正文投影（只取最终命中/进精排的几条）；调用方须分块 ≤900 个 id。
    @Query("SELECT id, doc_id AS docId, text FROM knowledge_chunk WHERE id IN (:ids)")
    suspend fun getTextsByIds(ids: List<String>): List<ChunkTextRow>

    // 某库任一已向量块（陈旧统计取实际 dim 基准用）。
    @Query("SELECT * FROM knowledge_chunk WHERE kb_id = :kbId AND embedding IS NOT NULL LIMIT 1")
    suspend fun firstEmbedded(kbId: String): KnowledgeChunkEntity?

    // 回填向量（成功一批写一批）。
    @Query("UPDATE knowledge_chunk SET embedding = :embedding, model = :model, dim = :dim WHERE id = :id")
    suspend fun updateEmbedding(id: String, embedding: ByteArray, model: String, dim: Int)

    @Query("SELECT COUNT(*) FROM knowledge_chunk WHERE doc_id = :docId")
    suspend fun countByDoc(docId: String): Int

    // 陈旧块数：已向量但 model/dim 与库当前配置不一致。
    @Query(
        "SELECT COUNT(*) FROM knowledge_chunk WHERE kb_id = :kbId AND embedding IS NOT NULL " +
            "AND (model IS NOT :model OR dim IS NOT :dim)"
    )
    suspend fun countStale(kbId: String, model: String, dim: Int): Int

}

private const val CANDIDATE_FILTER =
    "kb_id = :kbId AND embedding IS NOT NULL AND model = :model AND dim = :dim"

// rowid 是当前数据库的索引键。内容身份仍用文档块 UUID。
class ChunkVectorRow(
    val rowId: Long,
    val id: String,
    val embedding: ByteArray,
)

// 命中块正文投影行。
class ChunkTextRow(
    val id: String,
    val docId: String,
    val text: String,
)
