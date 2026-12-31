package com.mine.mio.feature.chat.message.parts

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ToolCallStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class MediaTaskCardTest {

    @Test
    fun `async image and video tools resolve to matching task cards on backgrounded and terminal wire receipts`() {
        val comfyJson = """{"taskId":"img-42","status":"running"}"""
        val comfyTerminalWithFooter = "$comfyJson\n\n[后台绘图终态: succeeded] 已生成 1 张图片"
        val videoPlainText = "✅ 已提交后台视频生成任务。\ntask_id: vid-99\nprofile: Seedance\nphase: queued"
        val videoTerminalWithFooter = "$videoPlainText\n\n[后台视频终态: completed] 已完成"

        // 正向：BACKGROUNDED（running=true + jobId）与终态真实 Rust 线协议载荷均正确解析
        assertEquals(
            MediaTaskCardKind.COMFY_IMAGE,
            mediaTaskCardKind(
                ChatMessagePart.Tool(
                    name = "media_generate_image_advanced",
                    content = comfyJson,
                    running = true,
                    status = ToolCallStatus.BACKGROUNDED,
                    jobId = "img-42",
                ),
            ),
        )
        assertEquals(
            MediaTaskCardKind.COMFY_IMAGE,
            mediaTaskCardKind(ChatMessagePart.Tool("media_generate_image_advanced", comfyTerminalWithFooter, running = false)),
        )
        assertEquals(
            MediaTaskCardKind.VIDEO,
            mediaTaskCardKind(
                ChatMessagePart.Tool(
                    name = "media_generate_video",
                    content = videoPlainText,
                    running = true,
                    status = ToolCallStatus.BACKGROUNDED,
                    jobId = "vid-99",
                ),
            ),
        )
        assertEquals(
            MediaTaskCardKind.VIDEO,
            mediaTaskCardKind(ChatMessagePart.Tool("media_generate_video", videoTerminalWithFooter, running = false)),
        )

        // 负向：前台流式/运行中（无回执）、无 taskId 回执与已退役旧名绝不触发媒体任务卡
        assertNull(
            mediaTaskCardKind(
                ChatMessagePart.Tool("media_generate_image_advanced", "", running = true, status = ToolCallStatus.STREAMING_ARGS),
            ),
        )
        assertNull(
            mediaTaskCardKind(
                ChatMessagePart.Tool("media_generate_image_advanced", comfyJson, running = true, status = ToolCallStatus.RUNNING),
            ),
        )
        assertNull(
            mediaTaskCardKind(
                ChatMessagePart.Tool("media_generate_video", "", running = true, status = ToolCallStatus.RUNNING),
            ),
        )
        assertNull(mediaTaskCardKind(ChatMessagePart.Tool("media_generate_image_advanced", "{}")))
        assertNull(mediaTaskCardKind(ChatMessagePart.Tool("media_generate_video", "Error: quota exceeded")))
        assertNull(mediaTaskCardKind(ChatMessagePart.Tool("generate_image_advanced", comfyJson)))
        assertNull(mediaTaskCardKind(ChatMessagePart.Tool("generate_video", videoPlainText)))
        assertNull(mediaTaskCardKind(ChatMessagePart.Tool("get_image_task", comfyJson)))
        assertNull(mediaTaskCardKind(ChatMessagePart.Tool("get_video_task", videoPlainText)))
        assertNull(mediaTaskCardKind(ChatMessagePart.Tool("web_search", comfyJson)))
    }

    @Test
    fun `status format omits empty detail without trailing separator`() {
        assertEquals("图片 · 生成中", comfyImageStatusText("生成中", ""))
        assertEquals("图片 · 已暂停 · 实例暂未找到任务", comfyImageStatusText("已暂停", "实例暂未找到任务"))
        assertEquals("视频 · 生成中", videoTaskStatusText("生成中", ""))
        assertEquals("视频 · 需要处理 · 已停止本地跟踪", videoTaskStatusText("需要处理", "已停止本地跟踪"))
    }
}
