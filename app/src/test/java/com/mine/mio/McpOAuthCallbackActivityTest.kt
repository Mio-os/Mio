package com.mine.mio

import android.content.Intent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class McpOAuthCallbackActivityTest {

    @Test
    fun `仅放行 mio mcp-oauth 回调 URI 并阻断无关深链`() {
        assertTrue(McpOAuthCallbackActivity.isOAuthCallbackUri("mio", "mcp-oauth"))
        assertFalse(McpOAuthCallbackActivity.isOAuthCallbackUri("mio", "chat"))
        assertFalse(McpOAuthCallbackActivity.isOAuthCallbackUri("https", "mcp-oauth"))
        assertFalse(McpOAuthCallbackActivity.isOAuthCallbackUri(null, "mcp-oauth"))
    }

    @Test
    fun `转发标记包含 NEW_TASK CLEAR_TOP SINGLE_TOP 以复用后台 MainActivity`() {
        val expected = Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_CLEAR_TOP or
            Intent.FLAG_ACTIVITY_SINGLE_TOP
        assertEquals(expected, McpOAuthCallbackActivity.FORWARD_FLAGS)
    }
}
