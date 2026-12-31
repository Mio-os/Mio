package com.mine.mio.core.domain.generation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GenerationContractsTest {

    @Test
    fun extractMediaTaskIdSupportsJobIdRustCamelCaseJsonFooterAndPlainTextVideoReceipt() {
        // 1. 优先取后端下发的非空 jobId（BACKGROUNDED / 已落库后台作业）
        assertEquals("job-99", extractMediaTaskId(content = "", jobId = "job-99"))
        assertEquals("job-99", extractMediaTaskId(content = "任意说明", jobId = "  job-99  "))

        // 2. Rust CreationTaskDto camelCase JSON（media_generate_image_advanced）
        val comfyRunningJson = """
            {
              "taskId": "comfy-42",
              "status": "running",
              "profileName": "SDXL"
            }
        """.trimIndent()
        assertEquals("comfy-42", extractMediaTaskId(comfyRunningJson))
        assertEquals("comfy-42", videoReceiptId(comfyRunningJson))

        // 3. 异步终态在 JSON 后拼接 `\n\n[后台绘图终态: ...]` 脚注破坏整串 JSON 时仍稳定提取首段 JSON 的 taskId
        val comfyTerminalWithFooter = "$comfyRunningJson\n\n[后台绘图终态: succeeded] 已生成 1 张图片"
        assertEquals("comfy-42", extractMediaTaskId(comfyTerminalWithFooter))

        // 4. Rust media_generate_video 纯文本回执及尾部拼接 `\n\n[后台视频终态: ...]`
        val videoPlainReceipt = """
            ✅ 已提交后台视频生成任务（完成后系统会自动推送结果回执，无需循环轮询；如需提前查看状态可用 job_output）。
            task_id: vid-7788
            profile: Seedance
            phase: queued
        """.trimIndent()
        assertEquals("vid-7788", extractMediaTaskId(videoPlainReceipt))
        assertEquals(
            "vid-7788",
            extractMediaTaskId("$videoPlainReceipt\n\n[后台视频终态: completed] 已生成视频"),
        )

        // 5. 兼容 snake_case JSON 回执
        assertEquals("legacy-1", extractMediaTaskId("""{"task_id":"legacy-1"}"""))
    }

    @Test
    fun extractMediaTaskIdReturnsNullOnInvalidOrReceiptLessPayloads() {
        assertNull(extractMediaTaskId(""))
        assertNull(extractMediaTaskId("   ", jobId = "   "))
        assertNull(extractMediaTaskId("Error: quota exceeded"))
        assertNull(extractMediaTaskId("""{"id":"v1"}"""))
        assertNull(extractMediaTaskId("""{"taskId":"   "}"""))
        assertNull(extractMediaTaskId("""{"task_id":""}"""))
        assertNull(extractMediaTaskId("""{"taskId":123}"""))
        assertNull(extractMediaTaskId("Error: missing task_id: none"))
    }
}
