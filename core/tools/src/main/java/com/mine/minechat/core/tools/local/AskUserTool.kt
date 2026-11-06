package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.tool.INTERACTION_TOOL_ID
import com.mine.minechat.core.domain.tool.PendingQuestion
import com.mine.minechat.core.domain.tool.QuestionBus
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import java.util.UUID
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// 模型提问工具 ask_user_question（#72 M4）：挂起等用户拍板——弹选项卡（可自填），答案作为工具结果回模型。
// 用户点停止 = 取消传播 = 问题作废（总线 finally 撤卡）。
class AskUserTool(private val bus: QuestionBus) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "向用户提一个需要拍板的问题：对话页弹出选项卡并挂起等待，用户点选或自填后答案回给你继续。" +
            "适合方案抉择、参数确认等必须用户决定的分叉；不要用它问开放式闲聊（直接正文问即可）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "question",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "要问的问题（一句话，自包含）")
                        },
                    )
                    put(
                        "options",
                        buildJsonObject {
                            put("type", "array")
                            put("description", "选项文案列表（1..8 项；用户也可自填选项外的答案）")
                            put("items", buildJsonObject { put("type", "string") })
                        },
                    )
                    put(
                        "multi_select",
                        buildJsonObject {
                            put("type", "boolean")
                            put("description", "允许多选（缺省 false = 单选，点选即回）")
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("question"); add("options") })
        },
        source = ToolSource.LOCAL,
        group = INTERACTION_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val question = arguments["question"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (question.isEmpty()) return ToolResultContent("❌ 缺少参数 question。", isError = true)
        val options = arguments["options"]?.let { runCatching { it.jsonArray }.getOrNull() }
            ?.mapNotNull { o -> o.jsonPrimitive.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
            ?.distinct()
            .orEmpty()
        if (options.isEmpty()) return ToolResultContent("❌ options 至少给一个选项。", isError = true)
        if (options.size > MAX_OPTIONS) {
            return ToolResultContent("❌ options 最多 $MAX_OPTIONS 项（当前 ${options.size} 项）。", isError = true)
        }
        val multiSelect = arguments["multi_select"]?.jsonPrimitive?.booleanOrNull ?: false
        val answer = bus.ask(
            PendingQuestion(
                id = UUID.randomUUID().toString(),
                question = question,
                options = options,
                multiSelect = multiSelect,
                createdAt = System.currentTimeMillis(),
            ),
        )
        return ToolResultContent("用户回答：$answer")
    }

    companion object {
        const val TOOL_NAME = "ask_user_question"
        const val MAX_OPTIONS = 8
    }
}