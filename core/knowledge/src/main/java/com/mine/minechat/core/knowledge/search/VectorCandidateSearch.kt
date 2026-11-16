package com.mine.minechat.core.knowledge.search

import androidx.room.Transactor.SQLiteTransactionType.DEFERRED
import androidx.room.useReaderConnection
import com.mine.minechat.core.knowledge.dao.ChunkVectorRow
import com.mine.minechat.core.knowledge.db.KnowledgeDatabase
import com.mine.minechat.core.knowledge.search.ann.AnnIndexStore
import com.mine.minechat.core.knowledge.search.ann.VectorBucket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.PriorityQueue

internal class VectorCandidateSearch(
    private val db: KnowledgeDatabase,
    private val ann: AnnIndexStore?,
    private val annMinimum: Int = 10_000,
) {
    private val chunks = db.knowledgeChunkDao()

    suspend fun rank(bucket: VectorBucket, query: FloatArray, limit: Int, threshold: Float): RankedVectors {
        val count = chunks.countCandidates(bucket.kbId, bucket.model, bucket.dimensions)
        if (count == 0) return RankedVectors(0, null, emptyList())

        val page: suspend (Long) -> List<ChunkVectorRow> = { after ->
            chunks.getCandidatePage(bucket.kbId, bucket.model, bucket.dimensions, after, PAGE_SIZE)
        }
        val scores = VectorScores(query, limit, threshold)
        if (count >= annMinimum && ann != null) {
            val keys = ann.recall(bucket, count, query, maxOf(200, 4 * limit), page)
            if (keys != null && keys.isNotEmpty()) {
                val rows = chunks.getCandidatesByRowId(bucket.kbId, bucket.model, bucket.dimensions, keys)
                if (rows.isNotEmpty()) {
                    return withContext(Dispatchers.Default) {
                        scores.add(rows)
                        scores.result(count)
                    }
                }
            }
        }

        return withContext(Dispatchers.Default) {
            db.useReaderConnection { connection ->
                connection.withTransaction(DEFERRED) {
                    var cursor = Long.MIN_VALUE
                    var scanned = 0
                    while (true) {
                        val rows = page(cursor)
                        if (rows.isEmpty()) break
                        scores.add(rows)
                        scanned += rows.size
                        cursor = rows.last().rowId
                    }
                    scores.result(scanned)
                }
            }
        }
    }

    private companion object {
        const val PAGE_SIZE = 256
    }
}

internal data class RankedVectors(
    val count: Int,
    val bestScore: Float?,
    val candidates: List<Pair<String, Float>>,
)

private class VectorScores(
    private val query: FloatArray,
    private val limit: Int,
    private val threshold: Float,
) {
    private data class Scored(val rowId: Long, val id: String, val score: Float)

    private val norm = Cosine.norm(query)
    private val worstFirst = compareBy<Scored> { it.score }.thenByDescending { it.rowId }
    private val top = PriorityQueue(limit.coerceAtLeast(1), worstFirst)
    private var best: Float? = null

    fun add(rows: List<ChunkVectorRow>) {
        for (row in rows) {
            val score = Cosine.similarityPrepared(query, norm, EmbeddingCodec.decode(row.embedding))
            best = best?.let { maxOf(it, score) } ?: score
            if (limit <= 0 || !(score >= threshold)) continue
            val candidate = Scored(row.rowId, row.id, score)
            if (top.size < limit) {
                top.add(candidate)
            } else if (worstFirst.compare(candidate, top.peek()) > 0) {
                top.poll()
                top.add(candidate)
            }
        }
    }

    fun result(count: Int) = RankedVectors(
        count,
        best,
        top.sortedWith(worstFirst.reversed()).map { it.id to it.score },
    )
}
