package com.mine.minechat.core.mobile.tool

import com.mine.minechat.core.domain.tool.MOBILE_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.mobile.MobileBridge
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// 剪贴板两件（M2 P1）：set 任何时刻可用；get 受系统限制——仅 MineChat 前台时可读。

class MobileClipboardGetTool(private val bridge: MobileBridge) : Tool {

    override val definition = ToolDefinition(
        name = "mobile_clipboard_get",
        description = "读取剪贴板文本。⚠ 系统限制：Android 10+ 只有前台应用可读剪贴板——" +
            "MineChat 在前台（用户正在对话）时可读；Agent 后台操作其他应用时读取会失败（返回空）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject { })
        },
        source = ToolSource.LOCAL,
        group = MOBILE_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val text = bridge.clipboardText()
            ?: return ToolResultContent("剪贴板为空，或当前不可读（系统限制后台应用读剪贴板）。")
        return ToolResultContent("剪贴板内容（${text.length} 字符）：\n$text")
    }
}

class MobileClipboardSetTool(private val bridge: MobileBridge) : Tool {

    override val definition = ToolDefinition(
        name = "mobile_clipboard_set",
        description = "把文本写进系统剪贴板（任何时刻可用）。配合「复制验证码」「向输入框粘贴内容」场景：" +
            "写入后可用 mobile_click_element 聚焦输入框再长按粘贴，或直接用 mobile_input_text。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("text", schemaProp("string", "要写入剪贴板的完整文本"))
            })
            put("required", buildJsonArray { add("text") })
        },
        source = ToolSource.LOCAL,
        group = MOBILE_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val text = arguments.optString("text") ?: return mobileErr("缺少参数 text（要写入的内容）")
        bridge.setClipboardText(text)
        return ToolResultContent("已复制 ${text.length} 个字符到剪贴板")
    }
}
