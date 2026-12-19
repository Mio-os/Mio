package com.mine.mio.core.model

import java.io.ByteArrayInputStream
import java.nio.file.Files
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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

    @Test
    fun `copyStreamBoundedToFile deletes partial file when exceeding cap`() {
        val dir = Files.createTempDirectory("mio-copy-bound").toFile()
        try {
            val target = dir.resolve("big.bin")
            val oversized = ByteArray(4096) { 7 }
            assertThrows(IllegalArgumentException::class.java) {
                copyStreamBoundedToFile(ByteArrayInputStream(oversized), target, maxBytes = 2048L, label = "图片")
            }
            assertFalse(target.exists(), "partial oversized file must be deleted on failure")

            val okTarget = dir.resolve("ok.bin")
            val valid = ByteArray(512) { 3 }
            copyStreamBoundedToFile(ByteArrayInputStream(valid), okTarget, maxBytes = 2048L, label = "图片")
            assertArrayEquals(valid, okTarget.readBytes())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `sanitizeSingleFileName strips traversal separators and control characters`() {
        assertEquals("font.ttf", sanitizeSingleFileName("../../evil/font.ttf", "fallback.ttf"))
        assertEquals("evil.ttf", sanitizeSingleFileName("..\\..\\evil.ttf", "fallback.ttf"))
        assertEquals("fallback.ttf", sanitizeSingleFileName("..", "fallback.ttf"))
        assertEquals("fallback.ttf", sanitizeSingleFileName("a..b.ttf", "fallback.ttf"))
        assertEquals("fallback.ttf", sanitizeSingleFileName("   ", "fallback.ttf"))
        assertEquals("my_font.ttf", sanitizeSingleFileName("my:font\u0000.ttf ", "fallback.ttf"))
    }
}
