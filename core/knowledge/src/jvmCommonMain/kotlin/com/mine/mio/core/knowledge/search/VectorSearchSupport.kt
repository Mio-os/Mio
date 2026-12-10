package com.mine.mio.core.knowledge.search

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.sqrt

// 向量 ↔ BLOB 编解码：小端 4B/维，Room ByteArray 列进出各用一次。
object EmbeddingCodec {

    fun encode(vector: FloatArray): ByteArray {
        val buffer = ByteBuffer.allocate(vector.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        vector.forEach { buffer.putFloat(it) }
        return buffer.array()
    }

    fun decode(bytes: ByteArray): FloatArray {
        val vector = FloatArray(bytes.size / 4)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(vector)
        return vector
    }
}

// 余弦相似度（暴力检索的数学核心）：维度不一致/空向量/零范数一律返回 0f 兜底不抛。
// similarityPrepared 供热路径复用预计算的查询范数，结果与 similarity 逐位一致。
object Cosine {

    fun similarity(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || a.size != b.size) return 0f
        var dot = 0f
        var normA = 0f
        var normB = 0f
        for (i in a.indices) {
            dot += a[i] * b[i]
            normA += a[i] * a[i]
            normB += b[i] * b[i]
        }
        if (normA == 0f || normB == 0f) return 0f
        return dot / (sqrt(normA) * sqrt(normB))
    }

    // L2 范数：查询向量每轮算一次，喂给 similarityPrepared。
    fun norm(v: FloatArray): Float {
        var sum = 0f
        for (x in v) sum += x * x
        return sqrt(sum)
    }

    // 查询范数已知时的相似度：求和次序与 similarity 一致，结果逐位相同。
    fun similarityPrepared(a: FloatArray, aNorm: Float, b: FloatArray): Float {
        if (a.isEmpty() || a.size != b.size) return 0f
        var dot = 0f
        var normB = 0f
        for (i in a.indices) {
            dot += a[i] * b[i]
            normB += b[i] * b[i]
        }
        if (aNorm == 0f || normB == 0f) return 0f
        return dot / (aNorm * sqrt(normB))
    }
}

// 按得分降序取前 k（候选 = 单库块数，直接全排足够）。
fun <T> List<Pair<T, Float>>.topKByScore(k: Int): List<Pair<T, Float>> =
    sortedByDescending { it.second }.take(k.coerceAtLeast(0))

// 查询向量的进程内缓存（TTL 过期 + 条数封顶）：同一问句重复检索不再重复打嵌入接口。
internal class QueryVectorCache(
    private val ttlNanos: Long = DEFAULT_TTL_NANOS,
    private val cap: Int = DEFAULT_CAP,
    private val clock: () -> Long = System::nanoTime,
) {
    private val entries = ConcurrentHashMap<String, Entry>()

    fun get(key: String): FloatArray? {
        val hit = entries[key] ?: return null
        if (clock() - hit.atNanos > ttlNanos) {
            entries.remove(key)
            return null
        }
        return hit.vector
    }

    fun put(key: String, vector: FloatArray) {
        if (entries.size >= cap) {
            evict()
        }
        entries[key] = Entry(vector, clock())
    }

    private fun evict() {
        val now = clock()
        entries.entries.removeAll { now - it.value.atNanos > ttlNanos }
        if (entries.size >= cap) {
            entries.entries.minByOrNull { it.value.atNanos }?.let { entries.remove(it.key) }
        }
    }

    private class Entry(val vector: FloatArray, val atNanos: Long)

    companion object {
        const val DEFAULT_TTL_NANOS: Long = 600L * 1_000_000_000L
        const val DEFAULT_CAP: Int = 16
    }
}
