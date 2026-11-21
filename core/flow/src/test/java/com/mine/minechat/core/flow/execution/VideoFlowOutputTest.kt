package com.mine.minechat.core.flow.execution

import com.mine.minechat.core.model.ChatMessagePart
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class VideoFlowOutputTest {
    @Test fun subsequentNodeReceivesTaskHandleEvenWhenModelOnlyAcknowledgesSubmission() {
        val receipt = """{"task_id":"local-1","status":"pending"}"""
        val tool = ChatMessagePart.Tool("generate_video", receipt)
        assertEquals("已提交\n$receipt", flowOutput(listOf(tool, ChatMessagePart.Text("已提交"))))
        assertEquals(receipt, flowOutput(listOf(tool, tool)))
        assertEquals("请查询 local-1", flowOutput(listOf(tool, ChatMessagePart.Text("请查询 local-1"))))
        assertEquals("", flowOutput(listOf(tool.copy(running = true), tool.copy(content = "error"),
            tool.copy(name = "generate_image"))))
    }
}
