package com.mine.mio.core.mobile

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream

class MobileShellServiceBoundTest {

    @Test
    fun `readBoundedAndDrain caps captured bytes while draining full stream`() {
        val payload = "A".repeat(1024) + "B".repeat(50_000)
        val input = ByteArrayInputStream(payload.toByteArray(Charsets.UTF_8))

        val captured = MobileShellService.readBoundedAndDrain(input, maxBytes = 1024)

        assertEquals(1024, captured.length)
        assertEquals("A".repeat(1024), captured)
        // Entire stream must be drained to EOF so child stdout pipe never blocks
        assertEquals(0, input.available())
    }
}
