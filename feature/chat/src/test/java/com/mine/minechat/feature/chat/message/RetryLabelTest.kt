package com.mine.minechat.feature.chat.message

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// 重试态文案：次数与原因都必须在场（用户投诉「转圈看不到在重试」的可见性契约）。
class RetryLabelTest {

    @Test
    fun `文案含次数与原因`() {
        assertEquals("正在重试 2/3 · 429 请求过频", retryLabel(attempt = 2, maxAttempts = 3, reason = "429 请求过频"))
    }

    @Test
    fun `首次重试也显次数`() {
        assertEquals("正在重试 1/3 · 请求超时", retryLabel(attempt = 1, maxAttempts = 3, reason = "请求超时"))
    }
}