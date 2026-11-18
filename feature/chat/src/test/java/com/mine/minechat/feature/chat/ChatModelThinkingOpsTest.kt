package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.session.nextThinkingSelection

import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.defaultThinking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

// 聊天面板思考档位写口口径单测：改选中档、等于默认归一 null、自定义模板不被冲掉。
class ChatModelThinkingOpsTest {

    @Test
    fun `未配置模型点默认档仍归一为 null`() {
        assertNull(nextThinkingSelection(null, ProviderType.OpenAI, 0))
    }

    @Test
    fun `未配置模型点高档写出协议默认的高档配置`() {
        val next = nextThinkingSelection(null, ProviderType.OpenAI, 3)!!
        assertEquals(ProviderType.OpenAI.defaultThinking().template, next.template)
        assertEquals(3, next.selectedIndex)
    }

    @Test
    fun `模型自定义模板时只改选中位`() {
        val custom = ProviderType.OpenAI.defaultThinking().copy(template = "{\"custom\": \$think}")
        val next = nextThinkingSelection(custom, ProviderType.OpenAI, 1)!!
        assertEquals("{\"custom\": \$think}", next.template)
        assertEquals(1, next.selectedIndex)
    }

    @Test
    fun `自定义模板选回默认档不归一 null`() {
        val custom = ProviderType.OpenAI.defaultThinking().copy(template = "{\"custom\": \$think}")
        val next = nextThinkingSelection(custom, ProviderType.OpenAI, 0)!!
        assertEquals(custom.template, next.template)
        assertEquals(0, next.selectedIndex)
    }

    @Test
    fun `越界档位钳到最后一档`() {
        val next = nextThinkingSelection(null, ProviderType.OpenAI, 99)!!
        assertEquals(ProviderType.OpenAI.defaultThinking().levels.lastIndex, next.selectedIndex)
    }
}
