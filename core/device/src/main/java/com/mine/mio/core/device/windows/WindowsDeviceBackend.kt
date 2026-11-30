package com.mine.mio.core.device.windows

import com.mine.mio.core.device.DeviceAppEntry
import com.mine.mio.core.device.DeviceBackend
import com.mine.mio.core.device.DeviceCapabilities
import com.mine.mio.core.device.DeviceElementHit
import com.mine.mio.core.device.DeviceForegroundApp
import com.mine.mio.core.device.DeviceOpResult
import com.mine.mio.core.device.DeviceScreenshot
import com.mine.mio.core.model.HostPlatform
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Windows 桌面操控后端（纯 JVM，零外部 DLL/JNI 依赖）：
 * 基于 DPI-Aware Win32 API + .NET UIAutomationClient + JVM ImageIO 等比缩放，
 * 提供与 Android 一致的截屏、控件树、点击、输入、滚轮、快捷键、窗口管理与剪贴板能力。
 */
class WindowsDeviceBackend(
    private val shotDir: File,
    private val runner: WindowsScriptRunner = ProcessWindowsScriptRunner(),
) : DeviceBackend {

    private val json = Json { ignoreUnknownKeys = true }

    override val capabilities = DeviceCapabilities(
        platform = HostPlatform.WINDOWS,
        headless = false,
        supportsUiTree = true,
        supportsScreenshot = true,
        supportsNotifications = false,
        supportsAdbShell = false,
        supportsRightClick = true,
        supportsHotkeys = true,
    )

    override suspend fun screenshot(): DeviceOpResult<DeviceScreenshot> = withContext(Dispatchers.IO) {
        if (!shotDir.exists() && !shotDir.mkdirs() && !shotDir.exists()) {
            return@withContext DeviceOpResult.Err("无法创建截图目录：${shotDir.absolutePath}")
        }
        val rawPng = File(shotDir, ".raw_${System.currentTimeMillis()}.png")
        try {
            val res = exec(WindowsDeviceScripts.SCREENSHOT, buildJsonObject { put("outPath", rawPng.absolutePath) }, 15_000L)
            if (res is DeviceOpResult.Err) {
                val msg = res.message
                return@withContext if (msg.contains("handle is invalid", ignoreCase = true) || msg.contains("句柄无效")) {
                    DeviceOpResult.Err("Windows 截屏不可用：当前处于锁屏、断开远程桌面或无交互桌面会话")
                } else {
                    res
                }
            }
            val dims = json.decodeFromString(ScreenDimsDto.serializer(), (res as DeviceOpResult.Ok).value)
            val src = ImageIO.read(rawPng)
                ?: return@withContext DeviceOpResult.Err("截屏图片解码失败")
            val scaled = WindowsDeviceHelpers.downscale(src, MAX_EDGE)
            WindowsDeviceHelpers.pruneOldShots(shotDir, MAX_KEEP)
            val suffix = String.format(Locale.ROOT, "%04x", (0..0xFFFF).random())
            val outFile = File(shotDir, "shot_${System.currentTimeMillis()}_$suffix.jpg")
            if (!ImageIO.write(scaled, "jpg", outFile)) {
                return@withContext DeviceOpResult.Err("截屏 JPEG 落盘失败")
            }
            DeviceOpResult.Ok(
                DeviceScreenshot(
                    fileUri = "file://${outFile.absolutePath.replace('\\', '/')}",
                    screenWidth = dims.width,
                    screenHeight = dims.height,
                    imageWidth = scaled.width,
                    imageHeight = scaled.height,
                ),
            )
        } catch (e: Exception) {
            DeviceOpResult.Err("Windows 截屏失败：${e.message ?: e.javaClass.simpleName}")
        } finally {
            rawPng.delete()
        }
    }

    override suspend fun dumpUi(full: Boolean, viaAdb: Boolean): DeviceOpResult<String> {
        val nodes = scanUiaNodes(full)
        if (nodes is DeviceOpResult.Err) return nodes
        val list = (nodes as DeviceOpResult.Ok).value
        if (list.isEmpty()) return DeviceOpResult.Ok("<window empty=\"true\" />")
        val xml = buildString {
            append("<window>\n")
            list.forEach { n ->
                val indent = "  ".repeat((n.depth + 1).coerceAtMost(8))
                append(indent).append("<node type=\"").append(WindowsDeviceHelpers.escapeXml(n.desc)).append("\"")
                if (n.text.isNotBlank()) append(" text=\"").append(WindowsDeviceHelpers.escapeXml(n.text.take(120))).append("\"")
                if (n.id.isNotBlank()) append(" id=\"").append(WindowsDeviceHelpers.escapeXml(n.id)).append("\"")
                append(" bounds=\"[").append(n.l).append(',').append(n.t).append("][").append(n.r).append(',').append(n.b).append("]\"")
                if (n.clickable) append(" click=\"1\"")
                if (n.editable) append(" edit=\"1\"")
                if (n.scrollable) append(" scroll=\"1\"")
                append(" />\n")
            }
            append("</window>")
        }
        return DeviceOpResult.Ok(xml)
    }

    override suspend fun findElements(
        text: String?,
        id: String?,
        desc: String?,
        exact: Boolean,
        limit: Int,
    ): DeviceOpResult<Pair<List<DeviceElementHit>, List<DeviceElementHit>>> {
        val nodes = scanUiaNodes(full = false)
        if (nodes is DeviceOpResult.Err) return nodes
        val list = (nodes as DeviceOpResult.Ok).value
        val hits = list.filter { n ->
            val okText = text == null || WindowsDeviceHelpers.matchText(n.text, text, exact)
            val okId = id == null || WindowsDeviceHelpers.matchText(n.id, id, exact)
            val okDesc = desc == null || WindowsDeviceHelpers.matchText(n.desc, desc, exact)
            okText && okId && okDesc
        }.take(limit).mapIndexed { idx, n -> n.toHit(idx) }

        val near = if (hits.isEmpty() && text != null) {
            list.filter { it.text.isNotBlank() }
                .sortedByDescending { WindowsDeviceHelpers.overlapScore(it.text, text) }
                .take(limit)
                .mapIndexed { idx, n -> n.toHit(idx) }
        } else {
            emptyList()
        }
        return DeviceOpResult.Ok(hits to near)
    }

    override suspend fun clickElement(
        text: String?,
        id: String?,
        desc: String?,
        exact: Boolean,
    ): DeviceOpResult<String> {
        val found = findElements(text, id, desc, exact, limit = 5)
        if (found is DeviceOpResult.Err) return found
        val (hits, near) = (found as DeviceOpResult.Ok).value
        if (hits.isEmpty()) {
            val suffix = if (near.isEmpty()) "没有相近候选" else "相近候选：\n${WindowsDeviceHelpers.formatDeviceHits(near)}"
            return DeviceOpResult.Ok("未找到匹配控件。$suffix\n可先用 device_dump_ui 或 device_screenshot 查看当前桌面。")
        }
        val target = hits.first()
        val tapRes = tap(target.centerX, target.centerY)
        if (tapRes is DeviceOpResult.Err) return tapRes
        val label = target.text.ifBlank { target.id }.ifBlank { target.desc }
        return DeviceOpResult.Ok("已点击「$label」(${target.centerX}, ${target.centerY})")
    }

    override suspend fun tap(x: Int, y: Int, button: String, doubleClick: Boolean): DeviceOpResult<String> {
        val payload = buildJsonObject {
            put("x", x)
            put("y", y)
            put("button", button)
            put("doubleClick", doubleClick)
        }
        val res = exec(WindowsDeviceScripts.TAP, payload, 10_000L)
        if (res is DeviceOpResult.Err) return res
        val verb = when {
            doubleClick -> "双击"
            button.equals("right", ignoreCase = true) -> "右键点击"
            button.equals("middle", ignoreCase = true) -> "中键点击"
            else -> "点击"
        }
        return DeviceOpResult.Ok("已$verb ($x, $y)")
    }

    override suspend fun longPress(x: Int, y: Int, durationMs: Long): DeviceOpResult<String> {
        val payload = buildJsonObject {
            put("x", x)
            put("y", y)
            put("durationMs", durationMs)
        }
        val res = exec(WindowsDeviceScripts.LONG_PRESS, payload, durationMs + 5_000L)
        return if (res is DeviceOpResult.Err) res else DeviceOpResult.Ok("已长按 ($x, $y) ${durationMs}ms")
    }

    override suspend fun swipe(direction: String, distance: Float): DeviceOpResult<String> {
        val payload = buildJsonObject {
            put("direction", direction)
            put("distance", distance.toDouble())
        }
        val res = exec(WindowsDeviceScripts.SWIPE_OR_SCROLL, payload, 10_000L)
        return if (res is DeviceOpResult.Err) res else DeviceOpResult.Ok("已向 $direction 滚动（强度 $distance）")
    }

    override suspend fun systemAction(action: String, hotkey: String?): DeviceOpResult<String> {
        val payload = buildJsonObject {
            put("action", action)
            put("hotkey", hotkey.orEmpty())
        }
        val res = exec(WindowsDeviceScripts.SYSTEM_ACTION, payload, 10_000L)
        return if (res is DeviceOpResult.Err) res else {
            val label = hotkey?.takeIf { it.isNotBlank() } ?: action
            DeviceOpResult.Ok("已执行系统快捷键：$label")
        }
    }

    override suspend fun inputText(
        text: String,
        targetText: String?,
        targetId: String?,
        targetDesc: String?,
    ): DeviceOpResult<String> {
        if (targetText != null || targetId != null || targetDesc != null) {
            val clicked = clickElement(targetText, targetId, targetDesc, exact = false)
            if (clicked is DeviceOpResult.Err) return clicked
            delay(200L)
        }
        val res = exec(WindowsDeviceScripts.UIA_INPUT_TEXT, buildJsonObject { put("text", text) }, 10_000L)
        return if (res is DeviceOpResult.Err) res else DeviceOpResult.Ok("已输入 ${text.length} 个字符")
    }

    override suspend fun scrollToElement(
        text: String,
        id: String?,
        desc: String?,
        direction: String,
        maxSwipes: Int,
    ): DeviceOpResult<String> {
        var swipes = 0
        while (true) {
            val found = findElements(text, id, desc, exact = false, limit = 1)
            if (found is DeviceOpResult.Err) return found
            if ((found as DeviceOpResult.Ok).value.first.isNotEmpty()) {
                return DeviceOpResult.Ok(
                    if (swipes == 0) "目标已在当前界面：「$text」" else "已滚动 $swipes 次找到「$text」",
                )
            }
            if (swipes >= maxSwipes) break
            val sw = swipe(direction, 0.5f)
            if (sw is DeviceOpResult.Err) return sw
            swipes++
            delay(350L)
        }
        return DeviceOpResult.Ok("滚动 $swipes 次未找到「$text」")
    }

    override suspend fun getCurrentApp(): DeviceOpResult<DeviceForegroundApp> {
        val res = exec(WindowsDeviceScripts.FOREGROUND_APP, buildJsonObject {}, 10_000L)
        if (res is DeviceOpResult.Err) return res
        val dto = json.decodeFromString(ForegroundAppDto.serializer(), (res as DeviceOpResult.Ok).value)
        if (dto.appId.isBlank() && dto.title.isBlank()) {
            return DeviceOpResult.Err("当前未检测到前台窗口")
        }
        return DeviceOpResult.Ok(
            DeviceForegroundApp(
                appId = dto.appId.ifBlank { "pid:${dto.pid}" },
                activityOrProcess = dto.process,
                windowTitle = dto.title,
            ),
        )
    }

    override suspend fun listApps(filter: String?, limit: Int): DeviceOpResult<List<DeviceAppEntry>> {
        val payload = buildJsonObject {
            put("filter", filter.orEmpty())
            put("limit", limit)
        }
        val res = exec(WindowsDeviceScripts.LIST_APPS, payload, 10_000L)
        if (res is DeviceOpResult.Err) return res
        val raw = (res as DeviceOpResult.Ok).value.ifBlank { "[]" }
        val entries = decodeArrayOrSingle(raw, AppEntryDto.serializer())
            .map { DeviceAppEntry(label = it.label, id = it.id) }
        return DeviceOpResult.Ok(entries)
    }

    override suspend fun getAppInfo(appId: String): DeviceOpResult<String> {
        val res = exec(WindowsDeviceScripts.GET_APP_INFO, buildJsonObject { put("appId", appId) }, 10_000L)
        if (res is DeviceOpResult.Err) return res
        val dto = json.decodeFromString(AppInfoDto.serializer(), (res as DeviceOpResult.Ok).value)
        if (!dto.found) return DeviceOpResult.Err("未找到运行中的应用或窗口「$appId」（可用 device_list_apps 查看）")
        return DeviceOpResult.Ok(
            "进程名：${dto.name}\nPID：${dto.pid}\n窗口标题：${dto.title.ifBlank { "-" }}\n路径：${dto.path}\n响应中：${dto.responding}",
        )
    }

    override suspend fun launchApp(appId: String): DeviceOpResult<String> {
        val res = exec(WindowsDeviceScripts.LAUNCH_APP, buildJsonObject { put("appId", appId) }, 15_000L)
        return if (res is DeviceOpResult.Err) res else DeviceOpResult.Ok("已请求启动/激活应用：$appId")
    }

    override suspend fun openUrl(url: String): DeviceOpResult<String> {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) && !trimmed.startsWith("https://", ignoreCase = true)) {
            return DeviceOpResult.Err("仅支持 http:// 或 https:// 链接")
        }
        val res = exec(WindowsDeviceScripts.OPEN_URL, buildJsonObject { put("url", trimmed) }, 10_000L)
        return if (res is DeviceOpResult.Err) res else DeviceOpResult.Ok("已打开链接：$trimmed")
    }

    override suspend fun clipboardGet(): DeviceOpResult<String?> {
        val res = exec(WindowsDeviceScripts.CLIPBOARD_GET, buildJsonObject {}, 10_000L)
        if (res is DeviceOpResult.Err) return res
        val dto = json.decodeFromString(ClipboardDto.serializer(), (res as DeviceOpResult.Ok).value)
        return DeviceOpResult.Ok(if (dto.empty) null else dto.text)
    }

    override suspend fun clipboardSet(text: String): DeviceOpResult<String> {
        val res = exec(WindowsDeviceScripts.CLIPBOARD_SET, buildJsonObject { put("text", text) }, 10_000L)
        return if (res is DeviceOpResult.Err) res else DeviceOpResult.Ok("已复制 ${text.length} 个字符到剪贴板")
    }

    override suspend fun waitFor(
        element: String?,
        appId: String?,
        durationMs: Int?,
        timeoutMs: Int,
    ): DeviceOpResult<String> {
        val capped = timeoutMs.coerceAtLeast(100)
        if (durationMs != null) {
            val wait = durationMs.coerceAtMost(capped)
            delay(wait.toLong())
            return DeviceOpResult.Ok("已等待 $wait ms")
        }
        val deadline = System.currentTimeMillis() + capped
        while (System.currentTimeMillis() < deadline) {
            if (appId != null) {
                val cur = getCurrentApp()
                if (cur is DeviceOpResult.Ok &&
                    (cur.value.appId.equals(appId, ignoreCase = true) || cur.value.windowTitle.contains(appId, ignoreCase = true))
                ) {
                    return DeviceOpResult.Ok("已等到前台应用：$appId")
                }
            } else if (element != null) {
                val found = findElements(element, null, null, exact = false, limit = 1)
                if (found is DeviceOpResult.Ok && found.value.first.isNotEmpty()) {
                    return DeviceOpResult.Ok("已等到控件文本「$element」出现")
                }
            }
            delay(350L)
        }
        return DeviceOpResult.Ok("超时 $capped ms：未等到目标条件就绪")
    }

    private suspend fun scanUiaNodes(full: Boolean): DeviceOpResult<List<UiaNodeDto>> {
        val res = exec(WindowsDeviceScripts.UIA_SCAN, buildJsonObject { put("full", full) }, 15_000L)
        if (res is DeviceOpResult.Err) return res
        val raw = (res as DeviceOpResult.Ok).value.ifBlank { "[]" }
        return DeviceOpResult.Ok(decodeArrayOrSingle(raw, UiaNodeDto.serializer()))
    }

    private suspend fun exec(script: String, payload: JsonObject, timeoutMs: Long): DeviceOpResult<String> = try {
        val res = runner.run(script, payload, timeoutMs)
        if (res.exitCode != 0) {
            val err = res.stderr.ifBlank { res.stdout }.ifBlank { "exit=${res.exitCode}" }
            DeviceOpResult.Err("Windows 桌面操控失败：${err.take(600)}")
        } else {
            DeviceOpResult.Ok(res.stdout)
        }
    } catch (e: Exception) {
        DeviceOpResult.Err("Windows 桌面操控异常：${e.message ?: e.javaClass.simpleName}")
    }

    private fun <T> decodeArrayOrSingle(raw: String, serializer: kotlinx.serialization.KSerializer<T>): List<T> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed == "null") return emptyList()
        return if (trimmed.startsWith("[")) {
            json.decodeFromString(ListSerializer(serializer), trimmed)
        } else {
            listOf(json.decodeFromString(serializer, trimmed))
        }
    }

    companion object {
        const val MAX_EDGE = 1568
        private const val MAX_KEEP = 20
    }
}
