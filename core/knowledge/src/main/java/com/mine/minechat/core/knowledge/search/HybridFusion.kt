package com.mine.minechat.core.knowledge.search

// 混合检索融合（RRF：Reciprocal Rank Fusion）与双语查询分词提取，纯 Kotlin JVM 可单测。
internal object HybridFusion {

    private const val RRF_K = 60f
    private const val WEIGHT_VECTOR = 0.65f
    private const val WEIGHT_LEXICAL = 0.35f

    private val asciiTokenRegex = Regex("""[A-Za-z0-9][A-Za-z0-9_.\-]{1,}""")
    private val cjkRunRegex = Regex("""[\u4E00-\u9FFF\u3040-\u30FF\uAC00-\uD7AF]{2,}""")

    data class QueryTerms(
        // 适合 FTS4 unicode61 精确/短语匹配的英文、数字与标识符（如 McpClient、ERR_4042）
        val ftsTokens: List<String>,
        // 适合精确子串匹配的 CJK 连续词段（≥2 字）
        val cjkTerms: List<String>,
    ) {
        val isEmpty: Boolean get() = ftsTokens.isEmpty() && cjkTerms.isEmpty()
    }

    fun extractTerms(query: String): QueryTerms {
        val fts = asciiTokenRegex.findAll(query)
            .map { it.value.trim('.', '-', '_') }
            .filter { it.length >= 2 }
            .distinct()
            .take(8)
            .toList()
        val cjk = cjkRunRegex.findAll(query)
            .map { it.value }
            .flatMap { run ->
                if (run.length <= 6) sequenceOf(run)
                else sequenceOf(run) + (0..(run.length - 2)).step(2).map { run.substring(it, minOf(it + 2, run.length)) }
            }
            .filter { it.length >= 2 }
            .distinct()
            .take(8)
            .toList()
        return QueryTerms(ftsTokens = fts, cjkTerms = cjk)
    }

    // RRF 融合向量检索与词法检索候选：
    // - 词法无命中时原样透传向量结果（零分数扰动）；
    // - 双路命中提升排序；纯词法精确命中可救回未达向量阈值的专有名词/代码片段。
    fun fuse(
        vectorHits: List<Pair<String, Float>>,
        lexicalHits: List<Pair<String, Float>>,
        limit: Int,
        threshold: Float,
    ): List<Pair<String, Float>> {
        if (limit <= 0) return emptyList()
        if (lexicalHits.isEmpty()) return vectorHits.take(limit)
        if (vectorHits.isEmpty()) {
            val maxLex = lexicalHits.maxOf { it.second }.coerceAtLeast(1e-4f)
            return lexicalHits.take(limit).map { (id, score) ->
                val calibrated = maxOf(threshold, (0.55f + 0.35f * (score / maxLex)).coerceIn(0f, 0.95f))
                id to calibrated
            }
        }

        val vecRanks = HashMap<String, Int>(vectorHits.size)
        val vecScores = HashMap<String, Float>(vectorHits.size)
        vectorHits.forEachIndexed { idx, (id, score) ->
            vecRanks.putIfAbsent(id, idx + 1)
            vecScores.putIfAbsent(id, score)
        }

        val lexRanks = HashMap<String, Int>(lexicalHits.size)
        val lexScores = HashMap<String, Float>(lexicalHits.size)
        val maxLex = lexicalHits.maxOf { it.second }.coerceAtLeast(1e-4f)
        lexicalHits.forEachIndexed { idx, (id, score) ->
            lexRanks.putIfAbsent(id, idx + 1)
            lexScores.putIfAbsent(id, score)
        }

        val allIds = LinkedHashSet<String>(vectorHits.size + lexicalHits.size).apply {
            vectorHits.forEach { add(it.first) }
            lexicalHits.forEach { add(it.first) }
        }

        return allIds.map { id ->
            val vr = vecRanks[id]
            val lr = lexRanks[id]
            val rrf = (if (vr != null) WEIGHT_VECTOR / (RRF_K + vr) else 0f) +
                (if (lr != null) WEIGHT_LEXICAL / (RRF_K + lr) else 0f)
            val display = vecScores[id] ?: maxOf(
                threshold,
                (0.55f + 0.35f * ((lexScores[id] ?: 0f) / maxLex)).coerceIn(0f, 0.95f),
            )
            Triple(id, rrf, display)
        }
            .sortedWith(compareByDescending<Triple<String, Float, Float>> { it.second }.thenByDescending { it.third })
            .take(limit)
            .map { it.first to it.third }
    }
}
