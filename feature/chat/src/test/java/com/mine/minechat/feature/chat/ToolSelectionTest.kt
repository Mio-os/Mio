package com.mine.minechat.feature.chat

import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.ThinkingConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * 工具组解析优先级（2026-10-25 修复）：
 * 主聊天 scope=null 时必须读会话 config 快照，否则「本会话」勾选的 agent 等组永远进不了请求。
 */
class ToolSelectionTest {

    private val assistant = Assistant(
        id = "a1",
        name = "助手",
        avatar = "",
        systemPrompt = "",
        modelId = "m1",
        localTools = listOf("moegirl"),
        enabledMcpTools = listOf("mcp-a"),
    )

    @Test
    fun `会话快照优先于助手当前值`() {
        val config = SessionConfig(localTools = listOf("agent"), enabledMcpTools = listOf("mcp-b"))

        assertEquals(listOf("agent"), resolveLocalTools(null, config, assistant))
        assertEquals(listOf("mcp-b"), resolveMcpTools(null, config, assistant))
    }

    @Test
    fun `无头 scope 优先于会话快照`() {
        val scope = GenerationScope(
            localTools = listOf("knowledge"),
            enabledMcpTools = listOf("mcp-scope"),
        )
        val config = SessionConfig(localTools = listOf("agent"), enabledMcpTools = listOf("mcp-b"))

        assertEquals(listOf("knowledge"), resolveLocalTools(scope, config, assistant))
        assertEquals(listOf("mcp-scope"), resolveMcpTools(scope, config, assistant))
    }

    @Test
    fun `无会话快照时回退助手当前值`() {
        assertEquals(listOf("moegirl"), resolveLocalTools(null, null, assistant))
        assertEquals(listOf("mcp-a"), resolveMcpTools(null, null, assistant))
    }

    @Test
    fun `空快照表示显式全关而不是回退助手`() {
        val config = SessionConfig()

        assertEquals(emptyList<String>(), resolveLocalTools(null, config, assistant))
        assertEquals(emptyList<String>(), resolveMcpTools(null, config, assistant))
    }

    @Test
    fun `思考档位也按会话快照优先`() {
        val config = SessionConfig(thinking = mapOf(ProviderType.OpenAI to ThinkingConfig(selectedIndex = 1)))
        val assistantThinking = mapOf(ProviderType.OpenAI to ThinkingConfig(selectedIndex = 0))

        assertEquals(config.thinking, resolveThinking(null, config, assistant.copy(thinking = assistantThinking)))
        assertEquals(assistantThinking, resolveThinking(null, null, assistant.copy(thinking = assistantThinking)))
    }
}