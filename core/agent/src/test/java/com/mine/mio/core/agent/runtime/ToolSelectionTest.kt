package com.mine.mio.core.agent.runtime

import com.mine.mio.core.model.SessionConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// 生成配置解析单测：本地工具组解析序与模型解析序。
class ToolSelectionTest {

    @Test
    fun `会话配置决定本地工具组`() {
        val config = SessionConfig(localTools = listOf("agent"))
        assertEquals(listOf("agent"), resolveLocalTools(null, config))
    }

    @Test
    fun `无头 scope 优先于会话配置`() {
        val scope = GenerationScope(sessionId = "s1", localTools = listOf("knowledge"))
        val config = SessionConfig(localTools = listOf("agent"))
        assertEquals(listOf("knowledge"), resolveLocalTools(scope, config))
    }

    @Test
    fun `无会话配置时默认空工具组`() {
        assertEquals(emptyList<String>(), resolveLocalTools(null, null))
    }

    @Test
    fun `空配置表示显式全关`() {
        val config = SessionConfig()
        assertEquals(emptyList<String>(), resolveLocalTools(null, config))
    }

    // ---- 模型解析序 ----

    @Test
    fun `会话自己的模型优先于配置默认模型`() {
        assertEquals("m-session", resolveModelId(null, "m-session", SessionConfig(chatModelId = "m1")))
    }

    @Test
    fun `无头覆盖优先于会话模型`() {
        assertEquals("m-scope", resolveModelId(GenerationScope(modelId = "m-scope"), "m-session", SessionConfig(chatModelId = "m1")))
    }

    @Test
    fun `会话空时回落配置默认模型`() {
        assertEquals("m1", resolveModelId(null, null, SessionConfig(chatModelId = "m1")))
        assertEquals("m1", resolveModelId(null, "", SessionConfig(chatModelId = "m1")))
    }
}
