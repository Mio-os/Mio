package com.mine.mio.core.plugin

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NodeArchiveExtractorPaxTest {

    private fun paxRecord(key: String, value: String): String {
        val bodyBytes = "$key=$value\n".toByteArray(Charsets.UTF_8).size
        var len = bodyBytes + 2
        while (true) {
            val candidate = "$len $key=$value\n"
            val actual = candidate.toByteArray(Charsets.UTF_8).size
            if (actual == len) return candidate
            len = actual
        }
    }

    @Test
    fun `parsePax handles multi-byte UTF-8 paths and ignores malformed len without crashing`() {
        val payload = (paxRecord("path", "node/中文路径/bin/node") + paxRecord("linkpath", "中文目标"))
            .toByteArray(Charsets.UTF_8)
        val pairs = mutableMapOf<String, String>()
        NodeArchiveExtractor.parsePax(payload) { k, v -> pairs[k] = v }
        assertEquals("node/中文路径/bin/node", pairs["path"])
        assertEquals("中文目标", pairs["linkpath"])

        // len == space + 1 ("2 \n") must not throw StringIndexOutOfBoundsException
        val malformed = mutableMapOf<String, String>()
        NodeArchiveExtractor.parsePax("2 \n".toByteArray(Charsets.UTF_8)) { k, v -> malformed[k] = v }
        assertTrue(malformed.isEmpty())
    }
}
