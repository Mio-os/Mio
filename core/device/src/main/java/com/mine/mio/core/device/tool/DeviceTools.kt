package com.mine.mio.core.device.tool

import com.mine.mio.core.device.DeviceBackend
import com.mine.mio.core.device.DeviceElementHit
import com.mine.mio.core.device.DeviceOpResult
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.model.ToolResultContent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * 跨平台 Device use 统一工具聚合口：
 * - 无头平台（如 Linux 无头服务端，capabilities.headless=true）直接返回空列表，不暴露无效 GUI 工具；
 * - Android 与 Windows 共享核心 device_* 指令语义，并按平台能力条件挂载通知/Toast 与 ADB 通道。
 */
fun deviceTools(backend: DeviceBackend): List<Tool> {
    val caps = backend.capabilities
    if (caps.headless) return emptyList()
    return buildList {
        add(DeviceDumpUiTool(backend))
        add(DeviceFindElementTool(backend))
        add(DeviceGetCurrentAppTool(backend))
        if (caps.supportsNotifications) {
            add(DeviceReadNotificationsTool(backend))
            add(DeviceReadToastTool(backend))
        }
        add(DeviceTapTool(backend))
        add(DeviceLongPressTool(backend))
        add(DeviceSwipeTool(backend))
        add(DeviceSystemActionTool(backend))
        add(DeviceClickElementTool(backend))
        add(DeviceInputTextTool(backend))
        add(DeviceScrollToElementTool(backend))
        add(DeviceLaunchAppTool(backend))
        add(DeviceWaitForTool(backend))
        if (caps.supportsScreenshot) {
            add(DeviceScreenshotTool(backend))
        }
        add(DeviceListAppsTool(backend))
        add(DeviceGetAppInfoTool(backend))
        add(DeviceOpenUrlTool(backend))
        add(DeviceClipboardGetTool(backend))
        add(DeviceClipboardSetTool(backend))
        if (caps.supportsAdbShell) {
            add(DeviceAdbShellTool(backend))
        }
    }
}

internal fun deviceErr(message: String): ToolResultContent =
    ToolResultContent("❌ $message", isError = true)

internal inline fun <T> DeviceOpResult<T>.toToolResult(onOk: (T) -> ToolResultContent): ToolResultContent =
    when (this) {
        is DeviceOpResult.Ok -> onOk(value)
        is DeviceOpResult.Err -> deviceErr(message)
    }

internal fun formatHits(hits: List<DeviceElementHit>): String = hits.joinToString("\n") { h ->
    buildString {
        append("[").append(h.index).append("] ")
        if (h.text.isNotBlank()) append("text=").append(h.text).append(' ')
        if (h.desc.isNotBlank()) append("desc=").append(h.desc).append(' ')
        if (h.id.isNotBlank()) append("id=").append(h.id).append(' ')
        append("bounds=[").append(h.bounds[0]).append(',').append(h.bounds[1]).append("][")
            .append(h.bounds[2]).append(',').append(h.bounds[3]).append("]")
        append(" center=(").append(h.centerX).append(',').append(h.centerY).append(')')
        val flags = listOfNotNull(
            "click".takeIf { h.clickable },
            "edit".takeIf { h.editable },
            "scroll".takeIf { h.scrollable },
        ).joinToString(",")
        if (flags.isNotEmpty()) append(' ').append(flags)
    }
}

internal fun schemaProp(type: String, description: String): JsonObject = buildJsonObject {
    put("type", type)
    put("description", description)
}

internal fun JsonObject.optString(key: String): String? =
    this[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

internal fun JsonObject.optInt(key: String): Int? = this[key]?.jsonPrimitive?.intOrNull

internal fun JsonObject.optDouble(key: String): Double? = this[key]?.jsonPrimitive?.doubleOrNull

internal fun JsonObject.optBoolean(key: String): Boolean? = this[key]?.jsonPrimitive?.booleanOrNull
