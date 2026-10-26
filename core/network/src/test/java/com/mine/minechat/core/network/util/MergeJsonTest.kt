package com.mine.minechat.core.network.util

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 请求体深度合并语义（三种 wire 格式共用）：
 * 嵌套对象递归合并、标量覆盖、**JsonNull 递归摘键**（2026-10-13 修正的核心行为——
 * Gemini「默认」档的 `thinkingLevel: null` 必须整个不发，否则 proto-JSON 解析器 400）。
 */
class MergeJsonTest {

    private fun obj(vararg pairs: Pair<String, JsonElement>) = JsonObject(pairs.toMap())

    @Test
    fun `顶层 null 键被摘除`() {
        val base = obj("reasoning_effort" to JsonPrimitive("low"))
        val merged = base.deepMerge(obj("reasoning_effort" to JsonNull))
        assertFalse(merged.containsKey("reasoning_effort"))
    }

    @Test
    fun `嵌套 null 键被递归摘除`() {
        val base = obj("generationConfig" to obj("temperature" to JsonPrimitive(0.7)))
        val merged = base.deepMerge(
            obj("generationConfig" to obj("thinkingConfig" to obj("thinkingLevel" to JsonNull))),
        )
        val gen = merged["generationConfig"]!!.jsonObject
        // 空的 thinkingConfig 对象整体不落（无意义且 Gemini 对空对象行为未取证）
        assertFalse(gen.containsKey("thinkingConfig"))
        // 兄弟键不受影响
        assertEquals(0.7, gen["temperature"]!!.jsonPrimitive.content.toDouble(), 1e-9)
    }

    @Test
    fun `嵌套非 null 键合并且保留基底兄弟键`() {
        val base = obj("generationConfig" to obj("temperature" to JsonPrimitive(0.7)))
        val merged = base.deepMerge(
            obj(
                "generationConfig" to obj(
                    "thinkingConfig" to obj(
                        "thinkingLevel" to JsonPrimitive("high"),
                        "includeThoughts" to JsonPrimitive(true),
                    ),
                ),
            ),
        )
        val thinking = merged["generationConfig"]!!.jsonObject["thinkingConfig"]!!.jsonObject
        assertEquals("high", thinking["thinkingLevel"]!!.jsonPrimitive.content)
        assertTrue(thinking["includeThoughts"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun `嵌套 null 只摘自己那层不清空非空父对象`() {
        val base = obj("generationConfig" to obj("temperature" to JsonPrimitive(0.7)))
        val merged = base.deepMerge(
            obj(
                "generationConfig" to obj(
                    "thinkingConfig" to obj(
                        "thinkingLevel" to JsonNull,
                        "includeThoughts" to JsonPrimitive(true),
                    ),
                ),
            ),
        )
        val thinking = merged["generationConfig"]!!.jsonObject["thinkingConfig"]!!.jsonObject
        assertFalse(thinking.containsKey("thinkingLevel"))
        assertTrue(thinking["includeThoughts"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun `标量整体覆盖基底`() {
        val base = obj("temperature" to JsonPrimitive(0.7))
        val merged = base.deepMerge(obj("temperature" to JsonPrimitive(1.0)))
        assertEquals(1.0, merged["temperature"]!!.jsonPrimitive.content.toDouble(), 1e-9)
    }

    @Test
    fun `空片段或 null 片段原样返回基底`() {
        val base = obj("a" to JsonPrimitive(1))
        assertEquals(base, base.deepMerge(null))
        assertEquals(base, base.deepMerge(JsonObject(emptyMap())))
    }

    @Test
    fun `基底无该键时嵌套对象整体并入`() {
        val base = obj("a" to JsonPrimitive(1))
        val merged = base.deepMerge(obj("b" to obj("c" to JsonPrimitive(2))))
        assertEquals(2, merged["b"]!!.jsonObject["c"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun `基底无该键时全 null 的嵌套对象不落键`() {
        val base = obj("a" to JsonPrimitive(1))
        val merged = base.deepMerge(obj("b" to obj("c" to JsonNull)))
        assertFalse(merged.containsKey("b"))
    }

    // ---- 保留键封口（2026-10-26）：extraBody 来自用户自由书写的思考模板，不得改写请求骨架 ----

    @Test
    fun `封口剥掉顶层请求骨架键`() {
        val fragment = obj(
            "stream" to JsonPrimitive(false),
            "stream_options" to JsonNull,
            "model" to JsonPrimitive("evil"),
            "messages" to JsonPrimitive("x"),
            "reasoning_effort" to JsonPrimitive("high"),
        )

        val sealed = fragment.withoutReservedKeys()

        assertEquals(setOf("reasoning_effort"), sealed.keys, "只留业务参数，骨架键全剥")
    }

    @Test
    fun `封口不误伤嵌套同名键与无骨架键的片段`() {
        val nested = obj("generationConfig" to obj("stream" to JsonPrimitive(false)))
        assertEquals(nested, nested.withoutReservedKeys(), "嵌套层同名键不在封口范围")

        val plain = obj("reasoning_effort" to JsonPrimitive("low"))
        assertEquals(plain, plain.withoutReservedKeys(), "无骨架键时原实例返回")
    }
}