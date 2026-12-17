package com.mine.mio.core.mobile

import com.mine.mio.core.device.DeviceOpResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * BUG-0022 Android 设备后端 `openUrl` 边界单测：
 * 验证 `openValidatedUrl`（`AndroidDeviceBackend.openUrl` 的唯一执行路径）在构造 `Intent(ACTION_VIEW)` 之前
 * 失败关闭拒收危险协议与脏入参，并仅放行合法 `http://`/`https://` 地址。
 */
class AndroidDeviceOpenUrlTest {

    @Test
    fun `openValidatedUrl rejects dangerous schemes and control chars without launching Intent`() {
        val launched = mutableListOf<String>()

        for (bad in listOf(
            "javascript:alert(1)",
            "  JAVASCRIPT:alert(1) ",
            "file:///etc/passwd",
            "data:text/html,<script>alert(1)</script>",
            "vbscript:msgbox(1)",
            "intent://scan",
            "content://com.android.contacts/data",
            "tel:10086",
            "http://",
            "https://",
            "http:///v1",
            "http:example.com",
            "http://127.0.0.1:0/test",
            "https://example.com/a b",
            "https://example.com/\u0000evil",
            "https://example.com/\u0007",
            "\nhttps://example.com",
            "https://example.com/\"--flag",
            "",
            "   ",
        )) {
            val res = openValidatedUrl(bad) { launched += it }
            assertTrue(res is DeviceOpResult.Err, "Android openUrl must reject '$bad', got: $res")
        }
        assertTrue(launched.isEmpty(), "rejected URLs must NEVER reach Intent/startActivity")
    }

    @Test
    fun `openValidatedUrl launches valid http and https boundaries and wraps launcher failures`() {
        val launched = mutableListOf<String>()

        val validCases = listOf(
            "https://example.com/path?q=1" to "https://example.com/path?q=1",
            "http://127.0.0.1:8080/test" to "http://127.0.0.1:8080/test",
            "  HTTPS://example.com:8443/a?b=1#sec  " to "HTTPS://example.com:8443/a?b=1#sec",
        )
        for ((raw, expected) in validCases) {
            val res = openValidatedUrl(raw) { launched += it }
            assertEquals(DeviceOpResult.Ok("已打开：$expected"), res)
        }
        assertEquals(validCases.map { it.second }, launched)

        val err = openValidatedUrl("https://example.com/no-browser") {
            throw IllegalStateException("No Activity found to handle Intent")
        }
        assertTrue(err is DeviceOpResult.Err)
        assertTrue((err as DeviceOpResult.Err).message.contains("No Activity found"))
    }
}
