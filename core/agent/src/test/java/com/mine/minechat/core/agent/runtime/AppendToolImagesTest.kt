package com.mine.minechat.core.agent.runtime

import com.mine.minechat.core.model.ChatMessagePart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 工具回媒体追加单测（[appendToolImages]，图片生成 D6/r1）：
 * 追加位置 = 工具行之后、顺序保持；空列表零变化（现行为不动）。
 */
class AppendToolImagesTest {

    @Test
    fun `工具结果带图时按序追加为 Image part`() {
        val parts = mutableListOf<ChatMessagePart>(
            ChatMessagePart.Tool("generate_image", "✅ 图片已生成", running = false),
        )
        appendToolImages(parts, listOf("file:///upload/gen_1_a.png", "file:///upload/gen_2_b.png"))

        assertEquals(3, parts.size)
        assertEquals((parts[1] as ChatMessagePart.Image).url, "file:///upload/gen_1_a.png")
        assertEquals((parts[2] as ChatMessagePart.Image).url, "file:///upload/gen_2_b.png")
        assertTrue(parts[0] is ChatMessagePart.Tool, "工具行本身不动，图落在其后")
    }

    @Test
    fun `空列表零变化`() {
        val parts = mutableListOf<ChatMessagePart>(
            ChatMessagePart.Text("正文"),
            ChatMessagePart.Tool("search_knowledge", "1. 结果"),
        )
        val snapshot = parts.toList()
        appendToolImages(parts, emptyList())
        assertEquals(snapshot, parts, "无图 = 现行为零变化（普通工具结果不受影响）")
    }
}
