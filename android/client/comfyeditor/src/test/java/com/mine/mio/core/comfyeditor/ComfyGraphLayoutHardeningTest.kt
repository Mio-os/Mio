package com.mine.mio.core.comfyeditor

import com.mine.mio.core.comfy.ComfyWorkflow
import com.mine.mio.core.model.log.MineLog
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// ComfyGraphLayout 畸形 JSON 抗崩溃回归 + 数值参数解析严格白名单回归。
class ComfyGraphLayoutHardeningTest {

    private val empty = JsonObject(emptyMap())

    @Test
    fun `ComfyGraphLayout skips malformed non-object nodes, bad original slots, and truncated links without crashing`() {
        val warnings = mutableListOf<String>()
        MineLog.install { level, tag, message, _ ->
            if (level == MineLog.Level.W && tag == "ComfyGraphLayout") warnings += message
        }
        try {
            val malformedNodes = buildJsonObject {
                // 反例 1：非对象节点
                put("bad_primitive", JsonPrimitive("corrupted"))
                put("bad_array", buildJsonArray { add(JsonPrimitive(1)) })
                // 正例 + 畸形连线混排：截断数组 ["1"]、非整数槽位 ["1", "oops"]、以及合法连线 ["1", 0]
                putJsonObject("1") {
                    put("class_type", "LoadImage")
                    putJsonObject("inputs") {
                        put("image", "ok.png")
                    }
                }
                putJsonObject("2") {
                    put("class_type", "SaveImage")
                    putJsonObject("inputs") {
                        put("images", buildJsonArray { add(JsonPrimitive("1")); add(JsonPrimitive(0)) })
                        put("truncated_link", buildJsonArray { add(JsonPrimitive("1")) })
                        put("non_int_slot", buildJsonArray { add(JsonPrimitive("1")); add(JsonPrimitive("not-an-int")) })
                    }
                }
                // 反例 2：inputs 为非对象
                putJsonObject("3") {
                    put("class_type", "SaveImage")
                    put("inputs", JsonPrimitive("not-an-object"))
                }
            }
            val malformedOriginal = buildJsonObject {
                putJsonArray("nodes") {
                    add(JsonPrimitive("not-a-node-object"))
                    add(buildJsonObject { put("title", "missing-id") })
                    add(
                        buildJsonObject {
                            put("id", "2")
                            putJsonArray("inputs") {
                                add(JsonPrimitive("not-a-slot"))
                                add(buildJsonObject { put("name", "images"); put("type", "IMAGE") })
                            }
                            putJsonArray("outputs") {
                                add(JsonArray(emptyList()))
                                add(buildJsonObject { put("name", "out"); put("type", "IMAGE") })
                            }
                        },
                    )
                }
            }
            val workflow = ComfyWorkflow(nodes = malformedNodes, original = malformedOriginal)

            val layout = ComfyGraphLayout(workflow, empty)

            // 正例：合法节点均完整布局，合法连线仍保留
            assertEquals(setOf("1", "2", "3"), layout.cards.keys)
            assertEquals(1, layout.wires.size)
            assertEquals("1", layout.wires.single().from.node)
            assertEquals("2", layout.wires.single().to.node)
            assertTrue(warnings.isNotEmpty(), "malformed nodes/slots must be logged via MineLog.w")
        } finally {
            MineLog.reset()
        }
    }

    @Test
    fun `importDocument rejects non-object JSON cleanly with IllegalArgumentException`() {
        assertThrows(IllegalArgumentException::class.java) {
            ComfyGraphLayout.importDocument("[1, 2, 3]", empty)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ComfyGraphLayout.importDocument("\"hello\"", empty)
        }
    }

    @Test
    fun `parseNumericParamPrimitive accepts numbers only and rejects boolean, null, string, and non-finite inputs`() {
        // 正例：整数与浮点数均正常解析
        assertEquals(42L, parseNumericParamPrimitive("42")?.longOrNull)
        assertEquals(-7L, parseNumericParamPrimitive(" -7 ")?.longOrNull)
        assertEquals(0L, parseNumericParamPrimitive("0")?.longOrNull)
        assertEquals(3.14, parseNumericParamPrimitive("3.14")?.doubleOrNull)
        assertEquals(1e5, parseNumericParamPrimitive("1e5")?.doubleOrNull)

        // 反例：true/false/null/字符串/数组/对象/空串/NaN 一律拒收，防止污染数值节点输入
        for (bad in listOf("true", "false", "null", "\"42\"", "", "   ", "[1]", "{}", "NaN", "Infinity", "abc")) {
            assertNull(parseNumericParamPrimitive(bad), "numeric parser must reject: $bad")
        }
    }
}
