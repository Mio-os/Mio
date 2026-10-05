package com.mine.minechat.feature.chat

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * 生成异常 → 文案映射单测（[generationErrorText]，错误分类 B）：
 * 网络族异常按类型映射中文提示（原始细节归抓包/日志页）/ 业务异常文案原样透传 / 无 message 回退类名 /
 * 中断已落库包装（[InterruptedWithPersistedPartial]）解包原因 + 标注「已保留」。
 */
class GenerationErrorTextTest {

    @Test
    fun `网络族异常映射中文提示`() {
        assertTrue(generationErrorText(UnknownHostException("api.example.com")).contains("域名解析失败"))
        assertTrue(generationErrorText(SocketTimeoutException("timeout")).contains("请求超时"))
        assertTrue(generationErrorText(ConnectException("refused")).contains("无法连接服务器"))
        assertTrue(generationErrorText(SSLException("handshake failed")).contains("证书"))
        assertTrue(generationErrorText(IOException("stream reset")).contains("网络请求失败"))
        // 停滞看门狗：okhttp 包装后的 InterruptedIOException 也走「请求超时」（父类分支，排在 SocketTimeoutException 之后）
        assertTrue(generationErrorText(InterruptedIOException("timeout")).contains("请求超时"))
    }

    @Test
    fun `业务异常文案原样透传`() {
        assertEquals("模型返回了空响应", generationErrorText(IllegalStateException("模型返回了空响应")))
        assertEquals("生成失败：内容被拦截：SAFETY", generationErrorText(IllegalStateException("生成失败：内容被拦截：SAFETY")))
    }

    @Test
    fun `中断已落库异常解包原因并标注已保留`() {
        val network = generationErrorText(InterruptedWithPersistedPartial(IOException("stream reset")))
        assertTrue(network.contains("网络请求失败"))
        assertTrue(network.contains("已保留"))
        // 业务异常（Failed 链路）被包装后原因文案仍原样保留
        val business = generationErrorText(InterruptedWithPersistedPartial(IllegalStateException("生成失败：内容被拦截：SAFETY")))
        assertTrue(business.contains("生成失败：内容被拦截：SAFETY"))
        assertTrue(business.contains("已保留"))
    }

    @Test
    fun `无 message 异常回退类名`() {
        assertEquals("RuntimeException", generationErrorText(RuntimeException()))
    }
}
