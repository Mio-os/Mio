package com.mine.mio.core.a2ui

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class A2uiEnvelopeCursorTest {
    @Test fun fragmentedEnvelopesMatchCanonicalReaderWithoutRescanningClosedObjects() {
        val source = (1..200).joinToString(",", "[", "]") { "{\"id\":$it,\"text\":\"brace } [ \\\" $it\",\"nested\":[1,2]}" }
        val cursor = A2uiEnvelopeCursor()
        for (end in 7 until source.length step 7) {
            val text = source.substring(0, end)
            assertEquals(A2uiEnvelopeReader.read(text), cursor.read(text), "offset=$end")
        }
        assertEquals(A2uiEnvelopeReader.read(source), cursor.read(source))
        assertEquals(source.length.toLong(), cursor.scannedChars)
        assertEquals(A2uiEnvelopeReader.read("[{\"new\":1}]"), cursor.read("[{\"new\":1}]"))
    }

    @Test fun healingAndMalformedTailKeepTheirExistingSemantics() {
        for (source in listOf("[{“id”:1},{“id”:2}]", "[{\"id\":1},,]", "[{\"id\":1},{bad]", "{\"id\":1}")) {
            val cursor = A2uiEnvelopeCursor()
            for (end in 1..source.length) assertEquals(A2uiEnvelopeReader.read(source.take(end)), cursor.read(source.take(end)))
        }
    }
}
