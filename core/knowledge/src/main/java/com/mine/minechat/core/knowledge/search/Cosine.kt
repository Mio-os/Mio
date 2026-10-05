package com.mine.minechat.core.knowledge.search

import kotlin.math.sqrt

/**
 * 余弦相似度（纯函数，JVM 单测；暴力检索的数学核心，方案 §7.2 零 ANN / 零 native）。
 * 防御语义：维度不一致 / 空向量 / 零范数一律返回 0f（陈旧块由调用方先行过滤，此处只兜底不抛）。
 *
 * [similarityPrepared] 是检索热路径用的重载（性能债务 #9）：一次检索里查询向量固定不变，
 * 原重载却对**每个候选**都重算一遍查询范数 ⇒ 去掉那 1/3 次乘法与一次开方。
 */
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

    /** L2 范数（查询向量每轮只需算一次，算完喂给 [similarityPrepared]）。 */
    fun norm(v: FloatArray): Float {
        var sum = 0f
        for (x in v) sum += x * x
        return sqrt(sum)
    }

    /**
     * 查询范数已知时的相似度：一趟循环同时求点积与 b 的范数。
     * 求和次序与 [similarity] 逐位一致（`a` 的平方和都按 index 升序累加）⇒ 结果**逐位相同**，
     * 不是「近似相同」（故检索结果与旧实现完全一致，见 `SearchMathTest` 的逐位断言）。
     */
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

/** 按得分降序取前 k（候选规模 = 单库块数，直接全排足够——万级块几十毫秒，方案 §7.2）。 */
fun <T> List<Pair<T, Float>>.topKByScore(k: Int): List<Pair<T, Float>> =
    sortedByDescending { it.second }.take(k.coerceAtLeast(0))
