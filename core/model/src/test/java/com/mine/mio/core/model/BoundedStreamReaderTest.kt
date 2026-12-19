package com.mine.mio.core.model

import java.io.ByteArrayInputStream
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BoundedStreamReaderTest {

    @Test
    fun `reads payload up to exact maxBytes without failing`() {
        val data = ByteArray(1024) { (it % 127).toByte() }
        val read = readStreamBounded(ByteArrayInputStream(data), maxBytes = 1024, label = "测试文件")
        assertArrayEquals(data, read)
    }

    @Test
    fun `rejects payload exceeding maxBytes immediately`() {
        val data = ByteArray(2049) { 1 }
        val ex = assertThrows(IllegalArgumentException::class.java) {
            readStreamBounded(ByteArrayInputStream(data), maxBytes = 2048, label = "预设文件")
        }
        assertTrue(ex.message.orEmpty().contains("预设文件"))
        assertTrue(ex.message.orEmpty().contains("上限"))
    }
}
