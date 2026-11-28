package com.mine.mio.core.domain.media

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Path
import javax.imageio.ImageIO

class JvmMediaCodecTest {

    @Test
    fun `probeImage reads png dimensions and mime without full decode`(@TempDir dir: Path) {
        val png = dir.resolve("sample.png").toFile()
        val img = BufferedImage(320, 180, BufferedImage.TYPE_INT_ARGB).apply {
            createGraphics().apply { color = Color.BLUE; fillRect(0, 0, 320, 180); dispose() }
        }
        ImageIO.write(img, "png", png)

        val bounds = JvmMediaCodec.probeImage(png)
        assertNotNull(bounds)
        assertEquals(320, bounds!!.width)
        assertEquals(180, bounds.height)
        assertEquals("image/png", bounds.mimeType)
    }

    @Test
    fun `encodeJpeg downscales preserving aspect ratio and outputs valid jpeg`(@TempDir dir: Path) {
        val png = dir.resolve("large.png").toFile()
        val img = BufferedImage(800, 400, BufferedImage.TYPE_INT_ARGB).apply {
            createGraphics().apply { color = Color.RED; fillRect(0, 0, 800, 400); dispose() }
        }
        ImageIO.write(img, "png", png)

        val encoded = JvmMediaCodec.encodeJpeg(png, maxEdge = 200, quality = 85)
        assertNotNull(encoded)
        assertEquals(200, encoded!!.width)
        assertEquals(100, encoded.height)
        assertEquals("image/jpeg", encoded.mimeType)
        assertTrue(encoded.bytes.size > 2)
        // JPEG SOI 魔数 0xFF 0xD8
        assertEquals(0xFF.toByte(), encoded.bytes[0])
        assertEquals(0xD8.toByte(), encoded.bytes[1])
    }

    @Test
    fun `probeImage returns null for non-image file`(@TempDir dir: Path) {
        val text = dir.resolve("not-image.txt").toFile().apply { writeText("hello") }
        assertNull(JvmMediaCodec.probeImage(text))
        assertNull(JvmMediaCodec.encodeJpeg(text, maxEdge = 200))
    }

    @Test
    fun `isVideoReadable validates mp4 ftyp header and rejects plain text`(@TempDir dir: Path) {
        val fakeMp4 = dir.resolve("clip.mp4").toFile().apply {
            writeBytes(byteArrayOf(0, 0, 0, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte()))
        }
        val bad = dir.resolve("bad.bin").toFile().apply { writeText("not a video file") }
        assertTrue(JvmMediaCodec.isVideoReadable(fakeMp4))
        assertFalse(JvmMediaCodec.isVideoReadable(bad))
    }
}
