package com.mine.mio.core.contentui.render

import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.zip.CRC32

class MarkdownParserCacheUpgradeTest {
    @Test
    fun oldParserArtifactsAreRejectedEvenWithAValidChecksum() {
        val artifact = MarkdownArtifact(emptyList(), listOf(
            DocumentBlock.Paragraph("p0", listOf(InlineNode.Text("body"))),
        ))
        val bytes = requireNotNull(FinalMarkdownCodec.encode(artifact, FinalMarkdownMaxEntry))
        assertNotNull(FinalMarkdownCodec.decode(bytes))
        ByteBuffer.wrap(bytes).putInt(2)
        val checksum = CRC32().apply { update(bytes, 0, bytes.size - Int.SIZE_BYTES) }.value.toInt()
        ByteBuffer.wrap(bytes).putInt(bytes.size - Int.SIZE_BYTES, checksum)
        assertNull(FinalMarkdownCodec.decode(bytes))
    }

    @Test
    fun theSameMessageCannotHitAnOldParserFilename() {
        val content = "Intro\n| H | V |\n| --- | --- |\n| one | two |"
        val previousDigest = MessageDigest.getInstance("SHA-256")
            .digest("2|reply|0|true|$content".toByteArray()).toHexString()
        val current = FinalMarkdownKey.of("session", "reply", 0, true, content)
        assertEquals(3, FinalMarkdownCodec.VERSION)
        assertNotEquals(previousDigest, current.digest)
    }
}
