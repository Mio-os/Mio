package com.mine.minechat.core.agent.runtime

import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.SessionConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// 生成配置解析单测：本地工具组解析序与模型解析序。
class ToolSelectionTest {

    private val assistant = Assistant(
        id = "a1",
        name = "助手",
        avatar = "",
        systemPrompt = "",
        modelId = "m1",
        localTools = listOf("moegirl"),
    )

    @Test
    fun `会话快照优先于助手当前值`() {
        val config = SessionConfig(localTools = listOf("agent"))
        assertEquals(listOf("agent"), resolveLocalTools(null, config, assistant))
    }

    @Test
    fun `无头 scope 优先于会话快照`() {
        val scope = GenerationScope(sessionId = "s1", localTools = listOf("knowledge"))
        val config = SessionConfig(localTools = listOf("agent"))
        assertEquals(listOf("knowledge"), resolveLocalTools(scope, config, assistant))
    }

    @Test
    fun `无会话快照时回退助手当前值`() {
        assertEquals(listOf("moegirl"), resolveLocalTools(null, null, assistant))
    }

    @Test
    fun `空快照表示显式全关而不是回退助手`() {
        val config = SessionConfig()
        assertEquals(emptyList<String>(), resolveLocalTools(null, config, assistant))
    }

    // ---- 模型解析序（session.modelId 唯一真相） ----

    @Test
    fun `会话自己的模型是唯一真相`() {
        assertEquals("m-session", resolveModelId(null, "m-session", assistant))
    }

    @Test
    fun `无头覆盖优先于会话模型`() {
        assertEquals("m-scope", resolveModelId(GenerationScope(modelId = "m-scope"), "m-session", assistant))
    }

    @Test
    fun `会话空时回落助手出厂值`() {
        assertEquals("m1", resolveModelId(null, null, assistant))
        assertEquals("m1", resolveModelId(null, "", assistant))
    }
}
