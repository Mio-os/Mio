package com.mine.minechat.core.network.chat

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// httpFailureMessage 单测：各状态码归专属可行动文案，未知码回退并保留状态码
class HttpFailureMessageTest {

    @Test
    fun `认证与权限状态码映射专属文案`() {
        assertTrue(httpFailureMessage(401).contains("认证失败"))
        assertTrue(httpFailureMessage(403).contains("无访问权限"))
        assertTrue(httpFailureMessage(404).contains("接口不存在"))
    }

    @Test
    fun `限流与服务端错误映射专属文案`() {
        assertTrue(httpFailureMessage(429).contains("触发限流"))
        assertTrue(httpFailureMessage(500).contains("服务端错误"))
        assertTrue(httpFailureMessage(503).contains("服务端错误"))
    }

    @Test
    fun `其余状态码回退请求失败并保留状态码`() {
        assertEquals("请求失败（418）", httpFailureMessage(418))
    }
}
