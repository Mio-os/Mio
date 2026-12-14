package com.mine.mio.core.domain.tool

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PluginPermissionTest {

    @Test
    fun `resolves exact and domain-scoped permission keys`() {
        assertEquals(PluginPermission.HTTP, PluginPermission.fromKey("http"))
        assertEquals(PluginPermission.HTTP, PluginPermission.fromKey("http:api.telegram.org"))
        assertEquals(PluginPermission.WEBSOCKET, PluginPermission.fromKey("ws:*.qq.com"))
        assertNull(PluginPermission.fromKey("unknown:foo"))
        assertNull(PluginPermission.fromKey("unknown"))
    }

    @Test
    fun `formats readable display labels with optional scope`() {
        assertEquals("网络请求", PluginPermission.displayLabel("http"))
        assertEquals("网络请求 (api.telegram.org)", PluginPermission.displayLabel("http:api.telegram.org"))
        assertEquals("WebSocket 长连接 (*.qq.com)", PluginPermission.displayLabel("ws:*.qq.com"))
        assertEquals("custom.perm", PluginPermission.displayLabel("custom.perm"))
    }

    @Test
    fun `resolveAll deduplicates multiple scoped keys under one permission`() {
        val resolved = PluginPermission.resolveAll(
            listOf("http:a.example.com", "http:b.example.com", "ws:c.example.com", "invalid"),
        )
        assertEquals(listOf(PluginPermission.HTTP, PluginPermission.WEBSOCKET), resolved)
    }
}
