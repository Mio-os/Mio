package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.domain.prompt.preset.StPresetMapper
import kotlinx.serialization.json.Json
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.chatRequest
import com.mine.minechat.core.model.defaultThinking
import com.mine.minechat.core.model.withNativeWebSearchEnabled
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class PresetRequestBoundaryTest {
    private val provider = Provider(id = "p", name = "test", type = ProviderType.OpenAIResponses)
    private val model = ModelInfo(
        id = "m", wireId = "gpt-5", name = "test", providerId = provider.id,
        temperature = 0f, topP = 0.8f, maxOutputTokens = 1024,
        thinking = provider.type.defaultThinking().copy(selectedIndex = 1),
    ).withNativeWebSearchEnabled(true)

    @Test
    fun `preset controls messages and its legacy request options are ignored`() {
        val first = preset("first")
        val json = """{"temperature":2,"top_p":0.1,"openai_max_tokens":11,"squash_system_messages":true,
            "prompts":[{"identifier":"x","content":"first","injection_trigger":["x"]}],
            "prompt_order":[{"order":[{"identifier":"x","enabled":true}]}]}"""
        val stripped = json.replace(""""temperature":2,"top_p":0.1,"openai_max_tokens":11,"squash_system_messages":true,""", "")
            .replace(""","injection_trigger":["x"]""", "")
        assertEquals(
            StPresetMapper.map(Json.parseToJsonElement(stripped), "legacy").copy(squashSystemMessages = true),
            StPresetMapper.map(Json.parseToJsonElement(json), "legacy"),
        )

        val a = model.chatRequest(provider, messages(first))
        val b = model.chatRequest(provider, messages(preset("second")))
        assertNotEquals(a.messages, b.messages)
        assertEquals(a, b.copy(messages = a.messages))
        assertEquals(0f, a.temperature)
        assertEquals(0.8f, a.topP)
        assertEquals(1024, a.maxTokens)
    }

    @Test
    fun `changing model with fixed messages changes request settings and preserves absent values`() {
        val messages = messages(preset("same"))
        val a = model.chatRequest(provider, messages)
        val b = model.copy(temperature = null, topP = null, maxOutputTokens = null, thinking = null)
            .withNativeWebSearchEnabled(false).chatRequest(provider, messages)
        assertEquals(a.messages, b.messages)
        assertNull(b.temperature)
        assertNull(b.topP)
        assertNull(b.maxTokens)
        assertNotEquals(a.extraBody, b.extraBody)
        assertNotEquals(a.nativeWebSearch, b.nativeWebSearch)
    }

    private fun messages(preset: TavernPreset): List<PromptMessage> = PromptBuilder.build(
        card = PipelineCard(name = "assistant", firstMes = "hello"),
        preset = preset,
        history = listOf(PipelineHistoryMessage("user", "question")),
    ).messages.map { PromptMessage(it.role, listOf(it.content)) }

    private fun preset(content: String) = TavernPreset(
        id = "preset", name = "preset",
        entries = listOf(
            PresetEntry(0, "custom", content = content),
            PresetEntry(1, "second-system", content = "keep a separate slot"),
            PresetEntry(2, "chatHistory", marker = true),
        ),
    )
}
