package com.mine.minechat.core.network.chat

import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.defaultThinking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

// Claude anthropic-beta 头推导回归：钉「字段 ⇒ 头」配对与默认绝不发头
class ClaudeBetaHeaderTest {

    private fun requestWith(extraBody: JsonObject?) = ChatStreamRequest(
        messages = listOf(PromptMessage("user", listOf("你好"))),
        modelId = "claude-sonnet-4-6",
        provider = Provider("p", "测试", ProviderType.Claude, apiKey = "k"),
        extraBody = extraBody,
    )

    // 走真实发送路径取头（测「发出去的请求」）
    private fun betaOf(extraBody: JsonObject?): String? =
        ClaudeStreamFormat.buildRequest(requestWith(extraBody)).header("anthropic-beta")

    private fun thinkingWith(block: String = "x"): JsonObject = buildJsonObject {
        put("thinking", buildJsonObject {
            put("type", "adaptive")
            put("display", "summarized")
            if (block == "block_binding") {
                put("block_binding", buildJsonObject { put("prefix_mismatch_behavior", "drop_block") })
            }
            if (block == "null_binding") put("block_binding", JsonNull)
            if (block == "updates") put("display", "updates")
        })
    }

    @Test
    fun `未注入任何片段时不发 anthropic-beta 头`() {
        assertNull(betaOf(null), "无配置 = 不该有任何 beta 头")
    }

    @Test
    fun `默认思考模板不发 anthropic-beta 头`() {
        // 官方默认档位不碰 block_binding/updates，请求形状不变
        assertNull(betaOf(ProviderType.Claude.defaultThinking().buildExtraBody()))
    }

    @Test
    fun `仅 thinking 无 beta 字段时不发头`() {
        assertNull(betaOf(thinkingWith()), "普通自适应思考不需要任何 beta 头")
    }

    @Test
    fun `block_binding 是 null 时不发头`() {
        // "block_binding": null 会被 deepMerge 摘掉，等价于没写
        assertNull(betaOf(thinkingWith("null_binding")))
    }

    @Test
    fun `配了 block_binding 才发前缀绑定 beta 头`() {
        assertEquals(ClaudeBetaHeaders.BLOCK_BINDING, betaOf(thinkingWith("block_binding")))
    }

    @Test
    fun `display 为 updates 时发进度更新 beta 头`() {
        assertEquals(ClaudeBetaHeaders.DISPLAY_UPDATES, betaOf(thinkingWith("updates")))
    }

    @Test
    fun `两个能力同时开启时按逗号合并`() {
        val both = buildJsonObject {
            put("thinking", buildJsonObject {
                put("type", "adaptive")
                put("display", "updates")
                put("block_binding", buildJsonObject { put("prefix_mismatch_behavior", "error") })
            })
        }
        val beta = betaOf(both)
        assertEquals("${ClaudeBetaHeaders.BLOCK_BINDING},${ClaudeBetaHeaders.DISPLAY_UPDATES}", beta)
    }

    @Test
    fun `block_binding 取 error 同样发头`() {
        // 显式声明官方默认值也必须带头（缺头即 400，与取值无关）
        val explicit = buildJsonObject {
            put("thinking", buildJsonObject {
                put("type", "adaptive")
                put("block_binding", buildJsonObject { put("prefix_mismatch_behavior", "error") })
            })
        }
        assertEquals(ClaudeBetaHeaders.BLOCK_BINDING, betaOf(explicit))
    }
}
