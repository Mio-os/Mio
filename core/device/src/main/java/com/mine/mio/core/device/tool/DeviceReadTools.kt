package com.mine.mio.core.device.tool

import com.mine.mio.core.device.DeviceBackend
import com.mine.mio.core.domain.tool.DEVICE_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class DeviceScreenshotTool(private val backend: DeviceBackend) : Tool {

    override val definition = ToolDefinition(
        name = "device_screenshot",
        description = "截取当前${backend.capabilities.platform.displayName}屏幕并作为图片传给模型查看（视觉通道）。" +
            "适用于控件树看不到的区域（Canvas/游戏/图片）：看图找目标后按返回文本里的换算式换算为屏幕坐标，再用 device_tap 点击。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject { })
        },
        source = ToolSource.LOCAL,
        group = DEVICE_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent =
        backend.screenshot().toToolResult { shot ->
            ToolResultContent(
                text = "✅ 已截图（屏幕 ${shot.screenWidth}×${shot.screenHeight}，图片 ${shot.imageWidth}×${shot.imageHeight}）：${shot.fileUri}\n" +
                    "坐标换算：x_tap = x_img × ${shot.screenWidth} ÷ ${shot.imageWidth}，" +
                    "y_tap = y_img × ${shot.screenHeight} ÷ ${shot.imageHeight}（x_img/y_img = 图片上的位置）",
                modelImages = listOf(shot.fileUri),
            )
        }
}

class DeviceDumpUiTool(private val backend: DeviceBackend) : Tool {

    override val definition = ToolDefinition(
        name = "device_dump_ui",
        description = "读取当前${backend.capabilities.platform.displayName}屏幕或前台窗口的界面控件树，返回精简 XML（文本/描述/控件 id/坐标/交互标志）。" +
            "查找单个控件优先用 device_find_element；Canvas/图片/游戏画面用 device_screenshot。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("full", schemaProp("boolean", "true = 不过滤（含全部节点）；缺省 false"))
                if (backend.capabilities.supportsAdbShell) {
                    put("via_adb", schemaProp("boolean", "true = Android 经 uiautomator dump 采集（需 ADB 已授权）；缺省 false"))
                }
            })
        },
        source = ToolSource.LOCAL,
        group = DEVICE_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val full = arguments.optBoolean("full") ?: false
        val viaAdb = arguments.optBoolean("via_adb") ?: false
        return backend.dumpUi(full = full, viaAdb = viaAdb).toToolResult(::ToolResultContent)
    }
}

class DeviceFindElementTool(private val backend: DeviceBackend) : Tool {

    override val definition = ToolDefinition(
        name = "device_find_element",
        description = "按文本/控件 id/描述查找当前界面控件，返回命中清单（序号、文本、bounds 与中心坐标、可交互标志）。" +
            "找到后点击优先用 device_click_element，坐标兜底用 device_tap(x, y)。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("text", schemaProp("string", "按显示文本查找（包含匹配，不区分大小写）"))
                put("id", schemaProp("string", "按控件资源 id / AutomationId 查找"))
                put("desc", schemaProp("string", "按内容描述 / 控件类型查找"))
                put("exact", schemaProp("boolean", "true = 精确全等匹配；缺省 false = 包含匹配"))
                put("limit", schemaProp("integer", "最多返回条数，缺省 5"))
            })
        },
        source = ToolSource.LOCAL,
        group = DEVICE_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val text = arguments.optString("text")
        val id = arguments.optString("id")
        val desc = arguments.optString("desc")
        if (text == null && id == null && desc == null) {
            return deviceErr("至少提供 text / id / desc 之一作为查找条件")
        }
        val exact = arguments.optBoolean("exact") ?: false
        val limit = arguments.optInt("limit")?.coerceIn(1, 20) ?: 5
        return backend.findElements(text, id, desc, exact, limit).toToolResult { (hits, near) ->
            if (hits.isEmpty()) {
                val candidates = if (near.isEmpty()) "没有可用的相近文本候选" else "相近候选：\n${formatHits(near)}"
                ToolResultContent("未找到匹配控件。$candidates\n可先用 device_dump_ui 查看当前界面结构。")
            } else {
                ToolResultContent("命中 ${hits.size} 个：\n${formatHits(hits)}")
            }
        }
    }
}

class DeviceGetCurrentAppTool(private val backend: DeviceBackend) : Tool {

    override val definition = ToolDefinition(
        name = "device_get_current_app",
        description = "获取当前前台应用/进程标识、活动或路径及窗口标题。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject { })
        },
        source = ToolSource.LOCAL,
        group = DEVICE_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent =
        backend.getCurrentApp().toToolResult { fg ->
            ToolResultContent(
                "app=${fg.appId}\nactivity=${fg.activityOrProcess}" +
                    if (fg.windowTitle.isBlank()) "" else "\ntitle=${fg.windowTitle}",
            )
        }
}

class DeviceReadNotificationsTool(private val backend: DeviceBackend) : Tool {

    override val definition = ToolDefinition(
        name = "device_read_notifications",
        description = "读取最近收到的系统通知与 Toast 文案（进程内缓冲，最多 20 条，新在下）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("limit", schemaProp("integer", "最多返回条数，缺省 10"))
            })
        },
        source = ToolSource.LOCAL,
        group = DEVICE_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val limit = arguments.optInt("limit")?.coerceIn(1, 20) ?: 10
        return backend.readNotifications(limit = limit, onlyToast = false).toToolResult { items ->
            if (items.isEmpty()) {
                ToolResultContent("暂无通知/Toast 记录。")
            } else {
                val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
                ToolResultContent(items.joinToString("\n") { "· [${fmt.format(Date(it.timestamp))}] ${it.source}: ${it.text}" })
            }
        }
    }
}

class DeviceReadToastTool(private val backend: DeviceBackend) : Tool {

    override val definition = ToolDefinition(
        name = "device_read_toast",
        description = "读取最近的 Toast 提示文案（进程内缓冲，新在下）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("limit", schemaProp("integer", "最多返回条数，缺省 5"))
            })
        },
        source = ToolSource.LOCAL,
        group = DEVICE_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val limit = arguments.optInt("limit")?.coerceIn(1, 20) ?: 5
        return backend.readNotifications(limit = limit, onlyToast = true).toToolResult { items ->
            if (items.isEmpty()) {
                ToolResultContent("暂无 Toast 记录。")
            } else {
                val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
                ToolResultContent(items.joinToString("\n") { "· [${fmt.format(Date(it.timestamp))}] ${it.source}: ${it.text}" })
            }
        }
    }
}
