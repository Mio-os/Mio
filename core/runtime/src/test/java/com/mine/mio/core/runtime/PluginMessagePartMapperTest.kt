package com.mine.mio.core.runtime

import com.mine.mio.core.model.ChatMessagePart
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PluginMessagePartMapperTest {

    @Test
    fun `NativeState 对插件隐身返回 null，常规分片正常映射`() {
        val nativeState = ChatMessagePart.NativeState(
            protocol = "claude",
            originProviderId = "p1",
            originModelId = "claude-sonnet-4-6",
            payload = buildJsonObject { put("signature", "secret_sig") },
            blockOrder = listOf("native", "text"),
        )
        assertNull(PluginMessagePartMapper.toDto(nativeState))

        val textDto = PluginMessagePartMapper.toDto(ChatMessagePart.Text("可见正文"))
        assertNotNull(textDto)
        assertEquals("text", textDto!!.type)
        assertEquals("可见正文", textDto.content)
    }
}
