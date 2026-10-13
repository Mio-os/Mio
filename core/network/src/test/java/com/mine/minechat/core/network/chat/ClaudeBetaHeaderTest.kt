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

/**
 * Claude `anthropic-beta` 头推导回归（2026-10-13 前缀绑定立项）。
 *
 * 事故形态（真机可复现）：官方把前缀绑定做成**字段 + beta 头成对**；只写字段不带头 → 400
 * `That setting requires the \`thinking-binding-controls-2026-08-01\` value in the \`anthropic-beta\` header.`
 * 本项目的思考配置是用户自由书写的 JSON 模板，**没有头这个编辑面** ⇒ 用户照文档写对字段也必 400。
 * 本组测试钉住「字段 ⇒ 头」的配对，以及**默认绝不发头**（不牵连大多数用户的请求形状）。
 */
class ClaudeBetaHeaderTest {

    private fun requestWith(extraBody: JsonObject?) = ChatStreamRequest(
        messages = listOf(PromptMessage("user", listOf("你好"))),
        modelId = "claude-sonnet-4-6",
        provider = Provider("p", "测试", ProviderType.Claude, emptyMap(), "k"),
        extraBody = extraBody,
    )

    /** 走真实发送路径取头（不测内部函数，测「发出去的请求」）。 */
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
        // 官方默认档位不碰 block_binding/updates ⇒ 存量用户请求形状不得被本特性改变
        assertNull(betaOf(ProviderType.Claude.defaultThinking().buildExtraBody()))
    }

    @Test
    fun `仅 thinking 无 beta 字段时不发头`() {
        assertNull(betaOf(thinkingWith()), "普通自适应思考不需要任何 beta 头")
    }

    @Test
    fun `block_binding 是 null 时不发头`() {
        // 模板写 "block_binding": null = 该键被 deepMerge 摘掉 ⇒ 等价于没写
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
        // 显式声明官方默认值也必须带头：字段本身缺头就是 400，与取值无关
        val explicit = buildJsonObject {
            put("thinking", buildJsonObject {
                put("type", "adaptive")
                put("block_binding", buildJsonObject { put("prefix_mismatch_behavior", "error") })
            })
        }
        assertEquals(ClaudeBetaHeaders.BLOCK_BINDING, betaOf(explicit))
    }
}
