package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.tool.INTERACTION_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import java.io.File
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// 交付工具 present（#72 M4）：把一个已存在的文件宣告为本次任务的成品——对话里产出交付卡
// （文件名 + 说明 + 打开按钮，打开走系统查看器）。basesFor = 相对路径的解析基目录（工作区根/上传目录等）。
class PresentTool(
    private val basesFor: suspend (sessionId: String) -> List<File>,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "把一个文件宣告为本次任务的交付物：在对话里产出交付卡（文件名 + 说明 + 打开按钮），" +
            "用户点开直接进系统查看器。文件须已存在（工作区相对路径 / file:// URI / 绝对路径）。" +
            "任务产出成品时用它交付；中间文件不要宣告。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "path",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "文件位置：工作区相对路径、file:// URI 或绝对路径")
                        },
                    )
                    put(
                        "description",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "一句话说明这个交付物是什么（显示在卡片上）")
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("path"); add("description") })
        },
        source = ToolSource.LOCAL,
        group = INTERACTION_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val path = arguments["path"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (path.isEmpty()) return ToolResultContent("❌ 缺少参数 path。", isError = true)
        val description = arguments["description"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (description.isEmpty()) return ToolResultContent("❌ 缺少参数 description。", isError = true)
        // 路径三形态复用 read_image 的解析（file:// 双回退 / 绝对 / bases 相对）
        val file = resolvePermittedImage(path, basesFor(call.sessionId), call)
            ?: return ToolResultContent("❌ 文件不存在：$path（工作区相对路径、file:// URI 或绝对路径）", isError = true)
        return ToolResultContent(
            text = "✅ 已交付：${file.name}（$description）——交付卡已展示给用户，可点开查看。",
            deliverables = listOf(ChatMessagePart.Deliverable(path = "file://" + file.absolutePath, description = description)),
        )
    }

    companion object {
        const val TOOL_NAME = "present"
    }
}