package com.mine.mio.core.device

import com.mine.mio.core.device.tool.deviceTools
import com.mine.mio.core.device.windows.PowerShellExecResult
import com.mine.mio.core.device.windows.WindowsDeviceBackend
import com.mine.mio.core.device.windows.WindowsScriptRunner
import com.mine.mio.core.domain.tool.DEVICE_TOOL_ID
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.HostPlatform
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class DeviceBackendRouterAndToolsTest {

    @Test
    fun `Linux routes to HeadlessDeviceBackend and exposes zero GUI tools`(@TempDir tempDir: File) {
        val backend = DeviceBackendRouter.resolve(platform = HostPlatform.LINUX, shotDir = tempDir)
        assertTrue(backend.capabilities.headless)
        assertEquals(HostPlatform.LINUX, backend.capabilities.platform)
        assertTrue(deviceTools(backend).isEmpty())
    }

    @Test
    fun `Windows routes to WindowsDeviceBackend and exposes 18 desktop tools without mobile-only ADB or toast`(@TempDir tempDir: File) {
        val backend = DeviceBackendRouter.resolve(platform = HostPlatform.WINDOWS, shotDir = tempDir)
        assertFalse(backend.capabilities.headless)
        assertTrue(backend.capabilities.supportsScreenshot)
        assertTrue(backend.capabilities.supportsRightClick)
        assertTrue(backend.capabilities.supportsHotkeys)
        assertFalse(backend.capabilities.supportsAdbShell)
        assertFalse(backend.capabilities.supportsNotifications)

        val tools = deviceTools(backend)
        val names = tools.map { it.definition.name }.toSet()
        assertEquals(18, tools.size)
        assertTrue(tools.all { it.definition.group == DEVICE_TOOL_ID })
        assertTrue("device_screenshot" in names)
        assertTrue("device_dump_ui" in names)
        assertTrue("device_tap" in names)
        assertTrue("device_system_action" in names)
        assertTrue("device_clipboard_get" in names)
        assertFalse("device_adb_shell" in names)
        assertFalse("device_read_toast" in names)
    }

    @Test
    fun `Android backend capability profile exposes all 21 tools including notifications and ADB shell`() {
        val fakeAndroid = object : DeviceBackend by HeadlessDeviceBackend(HostPlatform.ANDROID) {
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
        }
        val routed = DeviceBackendRouter.resolve(platform = HostPlatform.ANDROID, androidBackend = fakeAndroid)
        val names = deviceTools(routed).map { it.definition.name }.toSet()
        assertEquals(21, names.size)
        assertTrue("device_adb_shell" in names)
        assertTrue("device_read_notifications" in names)
        assertTrue("device_read_toast" in names)
    }

    @Test
    fun `WindowsDeviceBackend downscales 4K screenshot, parses UIA elements, and validates payloads`(@TempDir tempDir: File) = runBlocking {
        val capturedPayloads = mutableListOf<JsonObject>()
        val fakeRunner = WindowsScriptRunner { script, payload, _ ->
            capturedPayloads += payload
            when {
                payload.containsKey("outPath") -> {
                    val out = File(payload["outPath"]!!.jsonPrimitive.content)
                    val img = BufferedImage(3840, 2160, BufferedImage.TYPE_INT_RGB).apply {
                        createGraphics().apply {
                            color = Color.BLUE
                            fillRect(0, 0, 3840, 2160)
                            dispose()
                        }
                    }
                    ImageIO.write(img, "png", out)
                    PowerShellExecResult(0, """{"width":3840,"height":2160}""", "")
                }
                script.contains("UIAutomationClient") && !script.contains("ValuePattern") -> {
                    PowerShellExecResult(
                        0,
                        """[{"depth":0,"text":"Save","id":"btnSave","desc":"Button","l":100,"t":200,"r":220,"b":260,"clickable":true,"editable":false,"scrollable":false}]""",
                        "",
                    )
                }
                payload.containsKey("hotkey") -> PowerShellExecResult(0, """{"ok":true,"combo":"ctrl+s"}""", "")
                payload.containsKey("button") -> PowerShellExecResult(0, """{"ok":true}""", "")
                else -> PowerShellExecResult(0, """{"ok":true}""", "")
            }
        }
        val backend = WindowsDeviceBackend(shotDir = tempDir, runner = fakeRunner)
        val tools = deviceTools(backend).associateBy { it.definition.name }
        val shotTool = tools.getValue("device_screenshot")
        val call = ToolCallContext(tool = shotTool, name = shotTool.definition.name, arguments = buildJsonObject {}, sessionId = "s1")

        // 1. Screenshot downscales 3840x2160 -> 1568x882 and emits modelImages only
        val shotRes = tools.getValue("device_screenshot").invoke(buildJsonObject {}, call)
        assertFalse(shotRes.isError)
        assertEquals(1, shotRes.modelImages.size)
        assertTrue(shotRes.images.isEmpty())
        assertTrue(shotRes.text.contains("3840×2160"))
        assertTrue(shotRes.text.contains("1568×882"))

        // 2. UI dump & element find
        val dumpRes = tools.getValue("device_dump_ui").invoke(buildJsonObject {}, call)
        assertTrue(dumpRes.text.contains("text=\"Save\""))
        assertTrue(dumpRes.text.contains("id=\"btnSave\""))

        val findRes = tools.getValue("device_find_element").invoke(buildJsonObject { put("text", "Save") }, call)
        assertTrue(findRes.text.contains("center=(160,230)"))

        // 3. Tap right-click / double-click and hotkey
        val tapRes = tools.getValue("device_tap").invoke(
            buildJsonObject { put("x", 160); put("y", 230); put("button", "right"); put("double_click", false) },
            call,
        )
        assertTrue(tapRes.text.contains("右键点击"))

        val keyRes = tools.getValue("device_system_action").invoke(
            buildJsonObject { put("hotkey", "ctrl+s") },
            call,
        )
        assertTrue(keyRes.text.contains("ctrl+s"))

        // 4. Reject non-http(s) URL in openUrl
        val badUrl = tools.getValue("device_open_url").invoke(buildJsonObject { put("url", "file:///C:/Windows/win.ini") }, call)
        assertTrue(badUrl.isError)
    }

    @Test
    fun `live Windows read-only smoke test queries window list and handles screenshot gracefully`(@TempDir tempDir: File) = runBlocking {
        if (!HostPlatform.detectJvm().isWindows) return@runBlocking
        val backend = WindowsDeviceBackend(shotDir = tempDir)

        val apps = backend.listApps(limit = 10)
        assertTrue(apps is DeviceOpResult.Ok, "Expected listApps ok, got $apps")

        when (val shot = backend.screenshot()) {
            is DeviceOpResult.Ok -> {
                val value = shot.value
                assertTrue(value.screenWidth > 0 && value.screenHeight > 0)
                assertTrue(value.imageWidth in 1..WindowsDeviceBackend.MAX_EDGE)
                val jpegFile = File(value.fileUri.removePrefix("file://"))
                assertTrue(jpegFile.isFile && jpegFile.length() > 100L)
            }
            is DeviceOpResult.Err -> {
                // 锁屏/无交互桌面会话时必须给出可读中文提示（不得泄露 CLIXML 原始报错）
                assertFalse(shot.message.contains("CLIXML"), "Error leaked raw CLIXML: ${shot.message}")
                assertTrue(shot.message.contains("锁屏") || shot.message.contains("无交互桌面"), shot.message)
            }
        }
    }
}
