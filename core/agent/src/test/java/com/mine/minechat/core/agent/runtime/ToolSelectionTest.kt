package com.mine.minechat.core.agent.runtime

import com.mine.minechat.core.model.Assistant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * 生成作用域解析（#67 修订版）：工具勾选已从助手/会话/scope 退役（准入与常驻 = 全局开关，
 * 解析住 `core:domain` 的 poolTools/residentTools，见 `ToolExposureTest`）；本文件只测**模型解析序**。
 */
class ToolSelectionTest {

    private val assistant = Assistant(
        id = "a1",
        name = "助手",
        avatar = "",
        systemPrompt = "",
        modelId = "m1",
    )

    // ---- 模型解析序（P8 订阅化：session.modelId 唯一真相，UI 选中态退役） ----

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

    // ---- 工具排除集（scope 唯一的工具面覆盖：子代理摘 agent_run） ----

    @Test
    fun `排除集不覆盖时为 null`() {
        assertEquals(null, GenerationScope(sessionId = "s1").excludedTools)
        assertEquals(setOf("agent_run"), GenerationScope(sessionId = "s1", excludedTools = setOf("agent_run")).excludedTools)
    }
}
