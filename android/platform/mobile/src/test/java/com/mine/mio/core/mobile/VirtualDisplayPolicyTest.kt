package com.mine.mio.core.mobile

import java.io.BufferedReader
import java.io.PipedReader
import java.io.PipedWriter
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VirtualDisplayPolicyTest {

    @Test
    fun `API 29 uses safe non-trusted base flags while API 30-36 progressively enable isolation`() {
        val f29 = VirtualDisplayPolicy.flagsForSdk(29)
        assertTrue((f29 and VirtualDisplayPolicy.FLAG_PUBLIC) != 0)
        assertTrue((f29 and VirtualDisplayPolicy.FLAG_OWN_CONTENT_ONLY) != 0)
        assertTrue((f29 and VirtualDisplayPolicy.FLAG_SUPPORTS_TOUCH) != 0)
        assertEquals(0, f29 and VirtualDisplayPolicy.FLAG_TRUSTED)
        assertEquals(0, f29 and VirtualDisplayPolicy.FLAG_OWN_FOCUS)
        assertFalse(VirtualDisplayPolicy.supportsWindowsOnAllDisplays(29))
        assertFalse(VirtualDisplayPolicy.supportsDisplayImeHide(29))

        val f31 = VirtualDisplayPolicy.flagsForSdk(31)
        assertTrue((f31 and VirtualDisplayPolicy.FLAG_TRUSTED) != 0)
        assertEquals(0, f31 and VirtualDisplayPolicy.FLAG_OWN_FOCUS)
        assertTrue(VirtualDisplayPolicy.supportsWindowsOnAllDisplays(31))
        assertTrue(VirtualDisplayPolicy.supportsDisplayImeHide(31))

        val f35 = VirtualDisplayPolicy.flagsForSdk(35)
        assertTrue((f35 and VirtualDisplayPolicy.FLAG_TRUSTED) != 0)
        assertTrue((f35 and VirtualDisplayPolicy.FLAG_OWN_FOCUS) != 0)
        assertTrue((f35 and VirtualDisplayPolicy.FLAG_STEAL_TOP_FOCUS_DISABLED) != 0)
        assertTrue(VirtualDisplayPolicy.supportsVirtualDisplayConfig(35))
    }

    @Test
    fun `withProcessTimeout unblocks hung reader and reports timeout message`() {
        val pipeOut = PipedWriter()
        val pipeIn = PipedReader(pipeOut)
        val reader = BufferedReader(pipeIn)
        val killed = AtomicBoolean(false)
        val ex = assertThrows(IllegalStateException::class.java) {
            VirtualDisplayController.withProcessTimeout(
                timeoutMs = 80L,
                onTimeout = {
                    killed.set(true)
                    runCatching { pipeOut.close() }
                    runCatching { reader.close() }
                },
                timeoutMessage = { "vd-timeout-sentinel" },
            ) {
                reader.readLine()
            }
        }
        assertTrue(killed.get(), "watchdog must invoke onTimeout")
        assertTrue(ex.message?.contains("vd-timeout-sentinel") == true)
    }
}
