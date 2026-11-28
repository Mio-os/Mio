package com.mine.mio.feature.chat.message.parts

import com.mine.mio.core.model.ChatMessagePart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class MediaTaskCardTest {

    @Test
    fun `async image and video tools resolve to matching task cards only after receipt`() {
        assertEquals(MediaTaskCardKind.COMFY_IMAGE, mediaTaskCardKind(ChatMessagePart.Tool("generate_image_advanced", "{}")))
        assertEquals(MediaTaskCardKind.COMFY_IMAGE, mediaTaskCardKind(ChatMessagePart.Tool("get_image_task", "{}")))
        assertEquals(MediaTaskCardKind.VIDEO, mediaTaskCardKind(ChatMessagePart.Tool("generate_video", "{}")))
        assertEquals(MediaTaskCardKind.VIDEO, mediaTaskCardKind(ChatMessagePart.Tool("get_video_task", "{}")))
        assertNull(mediaTaskCardKind(ChatMessagePart.Tool("generate_image_advanced", "{}", running = true)))
        assertNull(mediaTaskCardKind(ChatMessagePart.Tool("generate_video", "{}", running = true)))
        assertNull(mediaTaskCardKind(ChatMessagePart.Tool("web_search", "{}")))
    }

    @Test
    fun `status format omits empty detail without trailing separator`() {
        assertEquals("图片 · 生成中", comfyImageStatusText("生成中", ""))
        assertEquals("图片 · 已暂停 · 实例暂未找到任务", comfyImageStatusText("已暂停", "实例暂未找到任务"))
        assertEquals("视频 · 生成中", videoTaskStatusText("生成中", ""))
        assertEquals("视频 · 需要处理 · 已停止本地跟踪", videoTaskStatusText("需要处理", "已停止本地跟踪"))
    }
}
