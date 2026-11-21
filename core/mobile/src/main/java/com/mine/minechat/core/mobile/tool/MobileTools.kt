package com.mine.minechat.core.mobile.tool

import com.mine.minechat.core.domain.tool.MOBILE_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.mobile.MobileAdb
import com.mine.minechat.core.mobile.MobileBridge
import com.mine.minechat.core.mobile.MobileCapture
import com.mine.minechat.core.mobile.MobileHit
import com.mine.minechat.core.model.ToolResultContent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File

// Mobile use 二十件聚合（app ToolCatalog 唯一装配口）：
// M1 无障碍通道十一件 + M2 视觉通道 screenshot + P1 八件 + M3 ADB 通道（adb_shell + 手势兜底注入）。
// 工具名全前缀 mobile_；服务未启用统一回引导文案（错误契约 = 方案 D8）。
fun mobileTools(
    bridge: MobileBridge,
    capture: MobileCapture,
    adb: MobileAdb,
    shotDir: File,
): List<Tool> = listOf(
    MobileDumpUiTool(bridge, adb),
    MobileFindElementTool(bridge),
    MobileGetCurrentAppTool(bridge),
    MobileReadNotificationsTool(bridge),
    MobileTapTool(bridge, adb),
    MobileSwipeTool(bridge, adb),
    MobileSystemActionTool(bridge),
    MobileClickElementTool(bridge),
    MobileInputTextTool(bridge),
    MobileLaunchAppTool(bridge),
    MobileWaitForTool(bridge),
    // M2 视觉通道
    MobileScreenshotTool(capture, shotDir),
    // M2 P1
    MobileListAppsTool(bridge),
    MobileGetAppInfoTool(bridge),
    MobileOpenUrlTool(bridge),
    MobileLongPressTool(bridge, adb),
    MobileScrollToElementTool(bridge),
    MobileClipboardGetTool(bridge),
    MobileClipboardSetTool(bridge),
    MobileReadToastTool(bridge),
    // M3 ADB 通道
    MobileAdbShellTool(adb),
)

// ---- 工具层共用小件 ----

// 错误统一口：❌ 前缀归这里；可读中文来自桥/查找器（不带前缀，workenv 同款口径）
internal fun mobileErr(message: String): ToolResultContent =
    ToolResultContent("❌ $message", isError = true)

// 服务未启用的统一前置检查；null = 通过继续，非 null = 直接回的错误结果
internal fun requireService(bridge: MobileBridge): ToolResultContent? =
    if (bridge.connected) null else mobileErr(MobileBridge.SERVICE_DISABLED_HINT)

// 命中清单 → 文本行（find_element 与 click_element miss 候选共用）
internal fun formatHits(hits: List<MobileHit>): String = hits.joinToString("\n") { h ->
    buildString {
        append("[").append(h.index).append("] ")
        if (h.text.isNotBlank()) append("text=").append(h.text).append(' ')
        if (h.desc.isNotBlank()) append("desc=").append(h.desc).append(' ')
        if (h.viewId.isNotBlank()) append("id=").append(h.viewId).append(' ')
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

// schema 属性小件
internal fun schemaProp(type: String, description: String): JsonObject = buildJsonObject {
    put("type", type)
    put("description", description)
}

internal fun JsonObject.optString(key: String): String? =
    this[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

internal fun JsonObject.optInt(key: String): Int? = this[key]?.jsonPrimitive?.intOrNull

internal fun JsonObject.optDouble(key: String): Double? = this[key]?.jsonPrimitive?.doubleOrNull

internal fun JsonObject.optBoolean(key: String): Boolean? = this[key]?.jsonPrimitive?.booleanOrNull
