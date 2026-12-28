package com.mine.mio.core.contentui

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class CodeContentTest {
    @Test fun validJsonKeepsTheFullSourceAndFormatsItsDisplay() {
        val raw = "{\"title\":\"工具\",\"values\":[1,2,3]}"
        val code = prepareJson(raw)
        assertEquals(raw, code.source)
        assertEquals("json", code.language)
        assertTrue(code.text.contains('\n'))
        assertEquals(Json.parseToJsonElement(raw), Json.parseToJsonElement(code.text))
    }

    @Test fun ordinaryToolTextIsNotLostDuringJsonPreparation() {
        listOf("", "plain tool result", "{\"incomplete\":", "<details>text</details>").forEach {
            assertEquals(it, prepareJson(it).text)
        }
    }

    @Test fun aLongResultIsNeverReplacedWithItsPreview() {
        val raw = (0 until 1500).joinToString(prefix = "[", postfix = "]") { "\"line-$it\"" }
        val code = prepareJson(raw)
        assertTrue(code.text.lines().size > 300)
        assertTrue(code.text.contains("line-1499"))
        assertEquals(Json.parseToJsonElement(raw), Json.parseToJsonElement(code.text))
    }

    @Test fun veryLargeResultsSkipReformattingWithoutTruncation() {
        val raw = "{\"data\":\"" + "x".repeat(250_000) + "\"}"
        val code = prepareJson(raw)
        assertSame(raw, code.source)
        assertSame(raw, code.text)
    }

    @Test fun quotedJsonStringsRemainJsonStrings() {
        assertEquals("\"result\"", prepareJson("\"result\"").text)
    }
}
