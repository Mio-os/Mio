package com.mine.minechat.core.repository

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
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
        assertTrue(decodeWebSearchSettings(null).services.isEmpty())
    }

    @Test
    fun `旧总开关关闭时升级保持服务停用并保留连接`() {
        val raw = """{"services":[{"id":"b","toolName":"brave_search","displayName":"Brave","connection":{"engine":"BRAVE","apiKey":"kept"}}]}"""
        val prior = Json.parseToJsonElement(raw).jsonObject
        val disabled = decodeWebSearchSettings(JsonObject(prior + ("enabled" to JsonPrimitive(false))).toString())
        assertTrue(disabled.available.isEmpty())
        val service = disabled.services.single()
        assertEquals("kept", service.connection.apiKey)
        assertEquals(listOf("brave_search"), disabled.copy(services = listOf(service.copy(enabled = true))).available.map { it.toolName })
    }
}
