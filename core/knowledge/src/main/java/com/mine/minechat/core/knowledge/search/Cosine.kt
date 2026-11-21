package com.mine.minechat.core.knowledge.search

import kotlin.math.sqrt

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
