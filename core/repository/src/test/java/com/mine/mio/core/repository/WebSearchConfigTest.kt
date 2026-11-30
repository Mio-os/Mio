package com.mine.mio.core.repository

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WebSearchConfigTest {
    @Test
    fun `标准搜索配置可无损往返编解码并忽略未知字段`() {
        val raw = """{"services":[{"id":"b","toolName":"brave_search","displayName":"Brave","connection":{"engine":"BRAVE","apiKey":"kept"},"enabled":true}],"unknown":1}"""
        val config = decodeWebSearchSettings(raw)
        assertEquals(config, decodeWebSearchSettings(Json.encodeToString(config)))
        assertEquals(listOf("brave_search"), config.available.map { it.toolName })
        assertEquals("kept", config.services.single().connection.apiKey)
        assertTrue(decodeWebSearchSettings(null).services.isEmpty())
        assertTrue(decodeWebSearchSettings("not-json").services.isEmpty())
    }
}
