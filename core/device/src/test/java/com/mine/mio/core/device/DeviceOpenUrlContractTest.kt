package com.mine.mio.core.device

import com.mine.mio.core.device.tool.DeviceOpenUrlTool
import com.mine.mio.core.device.windows.PowerShellExecResult
import com.mine.mio.core.device.windows.WindowsDeviceBackend
import com.mine.mio.core.device.windows.WindowsScriptRunner
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.HostPlatform
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * BUG-0022 `device_open_url` 与 `WindowsDeviceBackend.openUrl` 正反例契约单测：
 * 纯内存 Stub/Recording 后端，绝不拉起真实系统浏览器窗口。
 */
class DeviceOpenUrlContractTest {

    private class RecordingDeviceBackend : DeviceBackend by HeadlessDeviceBackend(HostPlatform.ANDROID) {
        val openedUrls = mutableListOf<String>()

        override val capabilities = DeviceCapabilities(
            platform = HostPlatform.ANDROID,
            headless = false,
            supportsUiTree = true,
            supportsScreenshot = true,
            supportsNotifications = true,
            supportsAdbShell = true,
            supportsRightClick = false,
            supportsHotkeys = false,
        )

        override suspend fun openUrl(url: String): DeviceOpResult<String> {
            openedUrls += url
            return DeviceOpResult.Ok("已打开：$url")
        }
    }

    private fun callCtx(tool: DeviceOpenUrlTool, args: JsonObject) =
        ToolCallContext(tool = tool, name = tool.definition.name, arguments = args, sessionId = "sess-open-url")

    @Test
    fun `DeviceOpenUrlTool rejects dangerous schemes, dirty inputs, and unknown keys without invoking backend`() = runBlocking {
        val backend = RecordingDeviceBackend()
        val tool = DeviceOpenUrlTool(backend)

        val badUrls = listOf(
            "javascript:alert(1)",
            "  JAVASCRIPT:alert(1) ",
            "file:///etc/passwd",
            "file:///C:/Windows/win.ini",
            "data:text/html,<script>alert(1)</script>",
            "vbscript:msgbox(1)",
            "intent://scan",
            "content://com.android.contacts/data",
            "ftp://example.com/a",
            "http://",
            "https://",
            "http:///v1",
            "http:example.com",
            "http://127.0.0.1:0/test",
            "https://example.com/a b",
            "https://example.com/\u0000evil",
            "https://example.com/\u0007",
            "\nhttps://example.com",
            "https://example.com/\"--gpu-launcher=calc",
            "https://example.com\\evil",
            "",
            "   ",
        )
        for (bad in badUrls) {
            val args = buildJsonObject { put("url", bad) }
            val res = tool.invoke(args, callCtx(tool, args))
            assertTrue(res.isError, "device_open_url must reject '$bad', got ok: ${res.text}")
        }

        val dirtyPayloads = listOf(
            buildJsonObject {},
            buildJsonObject { put("url", JsonNull) },
            buildJsonObject { put("url", 123) },
            buildJsonObject { put("url", true) },
            buildJsonObject { put("url", JsonArray(listOf(JsonPrimitive("https://example.com")))) },
        )
        for (dirty in dirtyPayloads) {
            val res = tool.invoke(dirty, callCtx(tool, dirty))
            assertTrue(res.isError, "device_open_url must reject dirty payload $dirty, got: ${res.text}")
        }

        val unknownArgs = buildJsonObject {
            put("url", "https://example.com")
            put("foo", 1)
        }
        val unknownRes = tool.invoke(unknownArgs, callCtx(tool, unknownArgs))
        assertTrue(unknownRes.isError, "device_open_url must reject unknown extra key `foo`")
        assertTrue(unknownRes.text.contains("foo") && unknownRes.text.contains("url"), unknownRes.text)

        assertTrue(backend.openedUrls.isEmpty(), "rejected inputs must NEVER reach DeviceBackend.openUrl")
    }

    @Test
    fun `DeviceOpenUrlTool accepts valid http and https boundaries and trims outer spaces`() = runBlocking {
        val backend = RecordingDeviceBackend()
        val tool = DeviceOpenUrlTool(backend)

        val validCases = listOf(
            "https://example.com/path?q=1" to "https://example.com/path?q=1",
            "http://127.0.0.1:8080/test" to "http://127.0.0.1:8080/test",
            "  HTTPS://example.com:8443/a?b=1#frag  " to "HTTPS://example.com:8443/a?b=1#frag",
            "http://[::1]:18080/health" to "http://[::1]:18080/health",
        )
        for ((input, expected) in validCases) {
            val args = buildJsonObject { put("url", input) }
            val res = tool.invoke(args, callCtx(tool, args))
            assertFalse(res.isError, "expected valid URL '$input', got error: ${res.text}")
            assertTrue(res.text.contains(expected), res.text)
        }
        assertEquals(validCases.map { it.second }, backend.openedUrls)
    }

    @Test
    fun `WindowsDeviceBackend openUrl fails closed before PowerShell runner and forwards valid urls`(@TempDir tempDir: File) = runBlocking {
        val invokedPayloads = mutableListOf<JsonObject>()
        val fakeRunner = WindowsScriptRunner { _, payload, _ ->
            invokedPayloads += payload
            PowerShellExecResult(0, """{"ok":true}""", "")
        }
        val backend = WindowsDeviceBackend(shotDir = tempDir, runner = fakeRunner)

        for (bad in listOf(
            "javascript:alert(1)",
            "  JAVASCRIPT:alert(1) ",
            "file:///C:/Windows/win.ini",
            "data:text/html,<script>alert(1)</script>",
            "vbscript:msgbox(1)",
            "intent://scan",
            "http://",
            "https://",
            "http:///v1",
            "https://example.com/a b",
            "https://example.com/\u0000evil",
            "https://example.com/\"&calc",
            "",
            "   ",
        )) {
            val res = backend.openUrl(bad)
            assertTrue(res is DeviceOpResult.Err, "WindowsDeviceBackend.openUrl must reject '$bad', got: $res")
        }
        assertTrue(invokedPayloads.isEmpty(), "rejected URLs must never invoke PowerShell Start-Process")

        val ok = backend.openUrl("  https://example.com/path?q=1  ")
        assertTrue(ok is DeviceOpResult.Ok, "expected ok, got: $ok")
        assertEquals(1, invokedPayloads.size)
        assertEquals("https://example.com/path?q=1", (invokedPayloads.single()["url"] as JsonPrimitive).content)
    }
}
