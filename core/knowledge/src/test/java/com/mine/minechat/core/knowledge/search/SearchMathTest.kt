package com.mine.minechat.core.knowledge.search

import com.mine.minechat.core.knowledge.chunk.DocParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

/** 检索数学件契约：余弦防御语义 + topK 排序截断 + 向量编解码可逆 + 文本抽取兜底。 */
class SearchMathTest {

    @Test
    fun `同向向量余弦为1`() {
        assertEquals(1f, Cosine.similarity(floatArrayOf(1f, 2f, 3f), floatArrayOf(2f, 4f, 6f)), 1e-6f)
    }

    @Test
    fun `正交向量余弦为0_反向为负1`() {
        assertEquals(0f, Cosine.similarity(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f)), 1e-6f)
        assertEquals(-1f, Cosine.similarity(floatArrayOf(1f, 0f), floatArrayOf(-1f, 0f)), 1e-6f)
    }

    @Test
    fun `维度不一致_空向量_零范数一律返回0不抛`() {
        assertEquals(0f, Cosine.similarity(floatArrayOf(1f, 2f), floatArrayOf(1f)))
        assertEquals(0f, Cosine.similarity(floatArrayOf(), floatArrayOf()))
        assertEquals(0f, Cosine.similarity(floatArrayOf(0f, 0f), floatArrayOf(1f, 2f)))
    }

    /**
     * 检索热路径用的重载必须与旧算路**逐位相同**（不是「近似」）：查询范数预计算省掉每个候选一次
     * 平方和，但求和次序未变 ⇒ 打分不变 ⇒ 检索结果与改动前完全一致。用随机向量测，比数值边界更能暴露次序错误。
     */
    @Test
    fun `预计算查询范数的相似度与旧算路逐位相同`() {
        val random = java.util.Random(20260925L)
        repeat(200) {
            val a = FloatArray(64) { (random.nextFloat() - 0.5f) * 4f }
            val b = FloatArray(64) { (random.nextFloat() - 0.5f) * 4f }
            assertEquals(
                Cosine.similarity(a, b).toRawBits(),
                Cosine.similarityPrepared(a, Cosine.norm(a), b).toRawBits(),
                "逐位不同 ⇒ 检索结果可能变化（随机向量 a=${a.contentToString()}）",
            )
        }
    }

    @Test
    fun `预计算重载的防御语义与旧算路一致`() {
        // 空 / 维度不一致 / 零范数：一律 0f，不抛
        assertEquals(0f, Cosine.similarityPrepared(floatArrayOf(), 0f, floatArrayOf()))
        assertEquals(0f, Cosine.similarityPrepared(floatArrayOf(1f, 2f), Cosine.norm(floatArrayOf(1f, 2f)), floatArrayOf(1f)))
        assertEquals(0f, Cosine.similarityPrepared(floatArrayOf(0f, 0f), 0f, floatArrayOf(1f, 2f)))
        // 范数取错（调用方传了别的向量的范数）也不该抛，只是数值不对——此处只断言不崩
        assertEquals(0f, Cosine.similarityPrepared(floatArrayOf(0f, 0f), 3f, floatArrayOf(1f, 2f)))
    }

    @Test
    fun `范数为L2且指向量不为零`() {
        assertEquals(5f, Cosine.norm(floatArrayOf(3f, 4f)), 1e-6f)
        assertEquals(0f, Cosine.norm(floatArrayOf()))
        assertEquals(0f, Cosine.norm(floatArrayOf(0f, 0f)))
    }

    @Test
    fun `topK按得分降序截断`() {
        val scored = listOf("a" to 0.3f, "b" to 0.9f, "c" to 0.6f, "d" to 0.1f)
        assertEquals(listOf("b" to 0.9f, "c" to 0.6f), scored.topKByScore(2))
        assertEquals(4, scored.topKByScore(99).size)
        assertTrue(scored.topKByScore(0).isEmpty())
    }

    @Test
    fun `向量编解码往返无损`() {
        val vector = floatArrayOf(0.123f, -4.56f, 789f, 0f)
        val decoded = EmbeddingCodec.decode(EmbeddingCodec.encode(vector))
        assertEquals(vector.size, decoded.size)
        vector.forEachIndexed { i, v -> assertTrue(abs(v - decoded[i]) < 1e-6f) }
        assertEquals(vector.size * 4, EmbeddingCodec.encode(vector).size)
    }

    @Test
    fun `文本抽取去BOM_空白内容抛可读异常`() {
        assertEquals("正文", DocParser.parse("text/plain", "\uFEFF正文".toByteArray(Charsets.UTF_8)))
        val e = assertThrows(IllegalStateException::class.java) {
            DocParser.parse("text/markdown", "  \n ".toByteArray())
        }
        assertTrue(e.message!!.contains("文件内容为空"))
    }
}
