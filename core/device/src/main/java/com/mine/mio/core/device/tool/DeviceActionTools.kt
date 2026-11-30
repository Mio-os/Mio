package com.mine.mio.core.device.tool

import com.mine.mio.core.device.DeviceBackend
import com.mine.mio.core.domain.tool.DEVICE_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class DeviceTapTool(private val backend: DeviceBackend) : Tool {

    override val definition = ToolDefinition(
        name = "device_tap",
        description = "点击屏幕上指定坐标（物理像素）。坐标来自 device_dump_ui / device_find_element 或 device_screenshot 换算结果。" +
            if (backend.capabilities.supportsRightClick) "桌面端另支持 button=left/right/middle 与 double_click=true。" else "",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("x", schemaProp("integer", "横坐标（像素）"))
                put("y", schemaProp("integer", "纵坐标（像素）"))
                if (backend.capabilities.supportsRightClick) {
                    put("button", schemaProp("string", "鼠标按键：left（默认）/ right / middle"))
                    put("double_click", schemaProp("boolean", "true = 双击；缺省 false"))
                }
            })
            put("required", buildJsonArray { add("x"); add("y") })
        },
        source = ToolSource.LOCAL,
        group = DEVICE_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val x = arguments.optInt("x") ?: return deviceErr("缺少参数 x（横坐标像素）")
        val y = arguments.optInt("y") ?: return deviceErr("缺少参数 y（纵坐标像素）")
        val button = arguments.optString("button")?.lowercase() ?: "left"
        val doubleClick = arguments.optBoolean("double_click") ?: false
        return backend.tap(x, y, button, doubleClick).toToolResult(::ToolResultContent)
    }
}

class DeviceLongPressTool(private val backend: DeviceBackend) : Tool {

    override val definition = ToolDefinition(
        name = "device_long_press",
        description = "长按屏幕指定坐标（duration_ms 缺省 800）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("x", schemaProp("integer", "横坐标（像素）"))
                put("y", schemaProp("integer", "纵坐标（像素）"))
                put("duration_ms", schemaProp("integer", "长按时长毫秒，缺省 800（200~3000）"))
            })
            put("required", buildJsonArray { add("x"); add("y") })
        },
        source = ToolSource.LOCAL,
        group = DEVICE_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val x = arguments.optInt("x") ?: return deviceErr("缺少参数 x（横坐标像素）")
        val y = arguments.optInt("y") ?: return deviceErr("缺少参数 y（纵坐标像素）")
        val duration = (arguments.optInt("duration_ms") ?: 800).coerceIn(200, 3_000).toLong()
        return backend.longPress(x, y, duration).toToolResult(::ToolResultContent)
    }
}

class DeviceSwipeTool(private val backend: DeviceBackend) : Tool {

    override val definition = ToolDefinition(
        name = "device_swipe",
        description = "滚动或滑动屏幕（direction: up/down/left/right，distance: 0.1~1.0，缺省 0.5）。" +
            "up = 内容向上滚（往下看更多），down/left/right 同理。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("direction", schemaProp("string", "方向：up / down / left / right"))
                put("distance", schemaProp("number", "滑动/滚动幅度 0.1~1.0，缺省 0.5"))
            })
            put("required", buildJsonArray { add("direction") })
        },
        source = ToolSource.LOCAL,
        group = DEVICE_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val direction = arguments.optString("direction")?.lowercase()
            ?: return deviceErr("缺少参数 direction（up/down/left/right）")
        val distance = (arguments.optDouble("distance")?.toFloat() ?: 0.5f).coerceIn(0.1f, 1.0f)
        return backend.swipe(direction, distance).toToolResult(::ToolResultContent)
    }
}

class DeviceSystemActionTool(private val backend: DeviceBackend) : Tool {

    override val definition = ToolDefinition(
        name = "device_system_action",
        description = "系统导航与快捷键：action 支持 back / home / recents / notifications。" +
            if (backend.capabilities.supportsHotkeys) "桌面端另支持 hotkey 组合键（如 ctrl+c、alt+f4、enter、esc）。" else "",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("action", schemaProp("string", "back / home / recents / notifications"))
                if (backend.capabilities.supportsHotkeys) {
                    put("hotkey", schemaProp("string", "可选组合键（如 ctrl+c、ctrl+v、alt+f4、enter、win+d），传此项时优先执行组合键"))
                }
            })
        },
        source = ToolSource.LOCAL,
        group = DEVICE_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val action = arguments.optString("action")?.lowercase().orEmpty()
        val hotkey = arguments.optString("hotkey")
        if (action.isEmpty() && hotkey == null) {
            return deviceErr("请提供 action（back/home/recents/notifications）或 hotkey")
        }
        return backend.systemAction(action, hotkey).toToolResult(::ToolResultContent)
    }
}

class DeviceClickElementTool(private val backend: DeviceBackend) : Tool {

    override val definition = ToolDefinition(
        name = "device_click_element",
        description = "按文本/控件 id/描述点击首个匹配控件（优先于坐标点击）。未命中时返回相近候选。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("text", schemaProp("string", "按显示文本查找"))
                put("id", schemaProp("string", "按控件 id 查找"))
                put("desc", schemaProp("string", "按内容描述查找"))
                put("exact", schemaProp("boolean", "true = 精确全等；缺省 false = 包含"))
            })
        },
        source = ToolSource.LOCAL,
        group = DEVICE_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val text = arguments.optString("text")
        val id = arguments.optString("id")
        val desc = arguments.optString("desc")
        if (text == null && id == null && desc == null) {
            return deviceErr("至少提供 text / id / desc 之一作为查找条件")
        }
        val exact = arguments.optBoolean("exact") ?: false
        return backend.clickElement(text, id, desc, exact).toToolResult(::ToolResultContent)
    }
}

class DeviceInputTextTool(private val backend: DeviceBackend) : Tool {

    override val definition = ToolDefinition(
        name = "device_input_text",
        description = "向当前焦点或目标输入框写入文本（不能为空）。可选 target_text/target_id/target_desc 先点击聚焦。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("text", schemaProp("string", "要输入的文本"))
                put("target_text", schemaProp("string", "先点击该文本所在控件以聚焦（可选）"))
                put("target_id", schemaProp("string", "按控件 id 定位输入框（可选）"))
                put("target_desc", schemaProp("string", "按描述定位输入框（可选）"))
            })
            put("required", buildJsonArray { add("text") })
        },
        source = ToolSource.LOCAL,
        group = DEVICE_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val text = arguments.optString("text") ?: return deviceErr("缺少参数 text（要输入的内容）")
        return backend.inputText(
            text = text,
            targetText = arguments.optString("target_text"),
            targetId = arguments.optString("target_id"),
            targetDesc = arguments.optString("target_desc"),
        ).toToolResult(::ToolResultContent)
    }
}

class DeviceScrollToElementTool(private val backend: DeviceBackend) : Tool {

    override val definition = ToolDefinition(
        name = "device_scroll_to_element",
        description = "持续滚动直到目标控件出现（direction 缺省 up，max_swipes 缺省 6）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("text", schemaProp("string", "目标控件文本"))
                put("id", schemaProp("string", "按控件 id 匹配（可选）"))
                put("desc", schemaProp("string", "按描述匹配（可选）"))
                put("direction", schemaProp("string", "滚动方向 up/down/left/right，缺省 up"))
                put("max_swipes", schemaProp("integer", "最多滚动次数，缺省 6"))
            })
            put("required", buildJsonArray { add("text") })
        },
        source = ToolSource.LOCAL,
        group = DEVICE_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val text = arguments.optString("text") ?: return deviceErr("缺少参数 text（目标控件文本）")
        val direction = arguments.optString("direction")?.lowercase() ?: "up"
        val maxSwipes = arguments.optInt("max_swipes")?.coerceIn(1, 20) ?: 6
        return backend.scrollToElement(
            text = text,
            id = arguments.optString("id"),
            desc = arguments.optString("desc"),
            direction = direction,
            maxSwipes = maxSwipes,
        ).toToolResult(::ToolResultContent)
    }
}

class DeviceWaitForTool(private val backend: DeviceBackend) : Tool {

    override val definition = ToolDefinition(
        name = "device_wait_for",
        description = "等待界面文本出现（element）、应用到前台（package）或固定时长（duration_ms）。超时返回当前状态不报错。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("element", schemaProp("string", "等待出现的文本"))
                put("package", schemaProp("string", "等待到前台的应用标识/包名/进程名"))
                put("duration_ms", schemaProp("integer", "固定等待毫秒数"))
                put("timeout_ms", schemaProp("integer", "总超时毫秒，缺省 10000"))
            })
        },
        source = ToolSource.LOCAL,
        group = DEVICE_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val element = arguments.optString("element")
        val pkg = arguments.optString("package")
        val duration = arguments.optInt("duration_ms")
        if (element == null && pkg == null && duration == null) {
            return deviceErr("至少提供 element / package / duration_ms 之一")
        }
        val timeout = (arguments.optInt("timeout_ms") ?: 10_000).coerceAtLeast(100)
        return backend.waitFor(element, pkg, duration, timeout).toToolResult(::ToolResultContent)
    }
}
