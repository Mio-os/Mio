package com.mine.mio.core.remote

import java.io.IOException
import kotlinx.coroutines.test.runTest
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class ServerEventStreamBoundsTest {
    @Test
    fun readSseLinesDeliversNormalAndEofFlushedFrames() = runTest {
        val raw = "data: {\"seq\":1}\r\n\r\ndata: {\"seq\":2}\ndata: line2"
        val received = mutableListOf<String>()
        ServerEventStream.readSseLines(Buffer().writeUtf8(raw), maxEventBytes = 1024L) {
            received += it
        }
        assertEquals(listOf("{\"seq\":1}", "{\"seq\":2}\nline2"), received)
    }

    @Test
    fun readSseLinesRejectsOversizedSingleLineWithoutOom() {
        val hugeLine = "data: " + "a".repeat(256) + "\n\n"
        assertThrows(IOException::class.java) {
            kotlinx.coroutines.runBlocking {
                ServerEventStream.readSseLines(Buffer().writeUtf8(hugeLine), maxEventBytes = 128L) {}
            }
        }
    }

    @Test
    fun readSseLinesRejectsOversizedMultiLineEventFrame() {
        val multi = buildString {
            repeat(8) { append("data: ").append("b".repeat(40)).append('\n') }
            append('\n')
        }
        assertThrows(IOException::class.java) {
            kotlinx.coroutines.runBlocking {
                ServerEventStream.readSseLines(Buffer().writeUtf8(multi), maxEventBytes = 128L) {}
            }
        }
    }
}
