package com.mine.minechat.core.repository

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WebSearchConfigTest {
    @Test
    fun `旧的所有连接迁成稳定标识符并保留凭据和草稿`() {
        val raw = """{"defaultEngine":"ZHIPU","connections":{"ZHIPU":{"engine":"ZHIPU","apiKey":"kept"},"SEARXNG":{"engine":"SEARXNG","instanceUrl":"https://search.example/"},"EXA":{"engine":"EXA"}}}"""
        val config = decodeWebSearchSettings(raw)
        assertEquals(config, decodeWebSearchSettings(raw))
        assertEquals(config, decodeWebSearchSettings(Json.encodeToString(config)))
        assertEquals(setOf("zhipu_search", "searxng_search", "exa_search"), config.services.map { it.toolName }.toSet())
        assertEquals(listOf("zhipu_search"), config.available.map { it.toolName })
        assertEquals("kept", config.services.first { it.toolName == "zhipu_search" }.connection.apiKey)
        assertTrue(config.copy(enabled = false).available.isEmpty())
        assertTrue(decodeWebSearchSettings(null).services.isEmpty())
    }
}
