package com.mine.mio.core.network.chat

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.Color
import java.awt.image.BufferedImage
import java.nio.file.Path
import java.util.Base64
import javax.imageio.ImageIO

class ImageEncoderJvmTest {

    @Test
    fun `encode converts local png to base64 jpeg via JvmMediaCodec`(@TempDir dir: Path) {
        val png = dir.resolve("pic.png").toFile()
        val img = BufferedImage(64, 32, BufferedImage.TYPE_INT_RGB).apply {
            createGraphics().apply { color = Color.GREEN; fillRect(0, 0, 64, 32); dispose() }
        }
        ImageIO.write(img, "png", png)

        val encoded = ImageEncoder.encode("file://${png.toURI().rawPath}")
        assertNotNull(encoded)
        assertEquals("image/jpeg", encoded!!.mime)
        val raw = Base64.getDecoder().decode(encoded.base64)
        assertTrue(raw.size > 2)
        assertEquals(0xFF.toByte(), raw[0])
        assertEquals(0xD8.toByte(), raw[1])
    }

    @Test
    fun `encode preserves gif bytes without re-encoding`(@TempDir dir: Path) {
        val gif = dir.resolve("anim.gif").toFile()
        val payload = "GIF89a\u0001\u0000\u0001\u0000\u0000\u0000\u0000;".toByteArray(Charsets.ISO_8859_1)
        gif.writeBytes(payload)

        val encoded = ImageEncoder.encode("file://${gif.toURI().rawPath}")
        assertNotNull(encoded)
        assertEquals("image/gif", encoded!!.mime)
        assertEquals(Base64.getEncoder().encodeToString(payload), encoded.base64)
    }
}
