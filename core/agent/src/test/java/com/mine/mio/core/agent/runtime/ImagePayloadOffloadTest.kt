package com.mine.mio.core.agent.runtime

import com.mine.mio.core.model.PromptImage
import com.mine.mio.core.model.PromptMessage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 图片超限识别与最老图片卸载单测（P1-2 防线 ③）。
class ImagePayloadOffloadTest {

    @Test
    fun `准确识别常见多模态图片超限错误且不误判普通报错`() {
        assertTrue(isImagePayloadLimitError("400 Bad Request: too many images in request"))
        assertTrue(isImagePayloadLimitError("Image size exceeds 20MB limit"))
        assertTrue(isImagePayloadLimitError("request payload size exceeds limit"))
        assertFalse(isImagePayloadLimitError("429 Too Many Requests"))
        assertFalse(isImagePayloadLimitError("context_length_exceeded"))
        assertFalse(isImagePayloadLimitError(null))
    }

    @Test
    fun `多图消息卸载最老一半图片并保留最新图片`() {
        val msgs = listOf(
            PromptMessage("system", listOf("sys")),
            PromptMessage("user", listOf("图1"), images = listOf(PromptImage("file:///1.png"))),
            PromptMessage("assistant", listOf("收到1")),
            PromptMessage("user", listOf("图2"), images = listOf(PromptImage("file:///2.png"))),
            PromptMessage("assistant", listOf("收到2")),
            PromptMessage("user", listOf("图3"), images = listOf(PromptImage("file:///3.png"))),
        )
        val offloaded = offloadOldestImages(msgs)
        assertNotNull(offloaded)
        assertTrue(offloaded!![1].images.isEmpty(), "最老的图1应被卸载")
        assertTrue(offloaded[1].texts.any { OFFLOADED_IMAGE_PLACEHOLDER in it })
        assertEquals(1, offloaded[3].images.size, "较新的图2保留")
        assertEquals(1, offloaded[5].images.size, "最新的图3保留")
    }

    @Test
    fun `无图片消息时返回null`() {
        val msgs = listOf(PromptMessage("user", listOf("纯文本")))
        assertNull(offloadOldestImages(msgs))
    }
}
