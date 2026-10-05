package com.mine.minechat.core.knowledge.search

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** 向量 ↔ BLOB 编解码：小端 4B/维（方案 §6.3），Room ByteArray 列进出各一次。 */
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
