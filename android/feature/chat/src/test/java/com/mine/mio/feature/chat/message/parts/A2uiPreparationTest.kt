package com.mine.mio.feature.chat.message.parts

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class A2uiPreparationTest {
    @Test fun appendedEnvelopesKeepParsedMessagesRatherThanReparsingThePrefix() {
        val source = (1..200).joinToString(",", "[", "]") {
            "{\"createSurface\":{\"surfaceId\":\"s$it\",\"catalogId\":\"test\"}}"
        }
        val owner = A2uiPreparation()
        var first: Any? = null
        for (end in 7 until source.length step 7) {
            val next = owner.prepare("<a2ui-json>" + source.take(end))
            next.messages.firstOrNull()?.let { if (first == null) first = it else assertSame(first, it) }
        }
        assertEquals(200, owner.prepare("<a2ui-json>$source</a2ui-json>").messages.size)
        assertEquals(200, owner.parsedEnvelopeCount)
    }
}
