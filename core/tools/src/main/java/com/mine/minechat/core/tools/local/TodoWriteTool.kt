package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.tool.TODO_TOOL_ID
import com.mine.minechat.core.domain.tool.TodoListStore
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.model.TodoItem
import com.mine.minechat.core.model.TodoPriority
import com.mine.minechat.core.model.TodoStatus
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// 任务清单工具 todo_write：整表替换语义，同时只允许一项 in_progress；清单落会话级内存态（TodoListStore），
// 聊天页进度卡实时渲染，不落库；结果文本回主模型。
class TodoWriteTool(
    private val store: TodoListStore,
    private val selection: ChatSelection,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "维护当前会话的任务清单（整表替换语义）：把多步任务拆成条目并标状态，" +
            "同时只允许一项 in_progress。清单会实时显示在聊天页的进度卡上，不落库（应用关闭即失）。" +
            "每次调用传完整清单（旧清单被整表覆盖）；任务全部完成或放弃时传空表清空。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "items",
                        buildJsonObject {
                            put("type", "array")
                            put("description", "完整任务清单（整表替换）")
                            put(
                                "items",
                                buildJsonObject {
                                    put("type", "object")
                                    put(
                                        "properties",
                                        buildJsonObject {
                                            put("content", buildJsonObject { put("type", "string"); put("description", "任务描述") })
                                            put("text", buildJsonObject { put("type", "string"); put("description", "任务描述（content 的兼容旧名）") })
                                            put(
                                                "status",
                                                buildJsonObject {
                                                    put("type", "string")
                                                    put("enum", buildJsonArray {
                                                        add("PENDING"); add("IN_PROGRESS"); add("COMPLETED")
                                                    })
                                                    put("description", "状态（缺省 PENDING）")
                                                },
                                            )
                                            put(
                                                "priority",
                                                buildJsonObject {
                                                    put("type", "string")
                                                    put("enum", buildJsonArray {
                                                        add("HIGH"); add("MEDIUM"); add("LOW")
                                                    })
                                                    put("description", "优先级（缺省 MEDIUM）")
                                                },
                                            )
                                        },
                                    )
                                    put("required", buildJsonArray { add("text") })
                                },
                            )
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("items") })
        },
        source = ToolSource.LOCAL,
        group = TODO_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: com.mine.minechat.core.domain.tool.ToolCallContext): ToolResultContent {
        val sessionId = call.sessionId.takeIf { it.isNotBlank() }
            ?: selection.selectedSessionId.value?.takeIf { it.isNotBlank() }
            ?: return ToolResultContent("❌ 任务清单缺少会话上下文（无选中会话）。", isError = true)
        val array = arguments["items"]?.let { runCatching { it.jsonArray }.getOrNull() }
            ?: return ToolResultContent("❌ items 必须是数组（[{text, status}]）。", isError = true)
        val items = array.map { element ->
            val obj = runCatching { element.jsonObject }.getOrNull()
                ?: return ToolResultContent("❌ items 每项必须是对象（{content, status, priority}）。", isError = true)
            // content 新名优先，text 兼容旧名
            val text = (obj["content"] ?: obj["text"])?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (text.isEmpty()) return ToolResultContent("❌ 任务条目 content 不能为空。", isError = true)
            val rawStatus = obj["status"]?.jsonPrimitive?.contentOrNull
            val status = rawStatus.toTodoStatus()
                ?: return ToolResultContent("❌ 未知状态「$rawStatus」（只认 PENDING/IN_PROGRESS/COMPLETED）。", isError = true)
            val rawPriority = obj["priority"]?.jsonPrimitive?.contentOrNull
            val priority = rawPriority.toTodoPriority()
                ?: return ToolResultContent("❌ 未知优先级「$rawPriority」（只认 HIGH/MEDIUM/LOW）。", isError = true)
            TodoItem(text = text, status = status, priority = priority)
        }
        if (items.count { it.status == TodoStatus.IN_PROGRESS } > 1) {
            return ToolResultContent("❌ 同时只允许一项 in_progress（当前给了多项）。", isError = true)
        }
        store.replace(sessionId, items)
        if (items.isEmpty()) return ToolResultContent("✅ 任务清单已清空。")
        val done = items.count { it.status == TodoStatus.COMPLETED }
        val doing = items.count { it.status == TodoStatus.IN_PROGRESS }
        val lines = items.joinToString("\n") { item ->
            val mark = when (item.status) {
                TodoStatus.COMPLETED -> "[x]"
                TodoStatus.IN_PROGRESS -> "[>]"
                TodoStatus.PENDING -> "[ ]"
            }
            "$mark ${item.text}"
        }
        val doingText = if (doing == 1) " · 1 进行中" else ""
        return ToolResultContent("✅ 任务清单已更新（${items.size} 项 · $done 完成$doingText）\n$lines")
    }

    private fun String?.toTodoStatus(): TodoStatus? = when (this?.uppercase()) {
        null, "" -> TodoStatus.PENDING
        "PENDING" -> TodoStatus.PENDING
        "IN_PROGRESS" -> TodoStatus.IN_PROGRESS
        "COMPLETED" -> TodoStatus.COMPLETED
        else -> null
    }

    private fun String?.toTodoPriority(): TodoPriority? = when (this?.uppercase()) {
        null, "" -> TodoPriority.MEDIUM
        "HIGH" -> TodoPriority.HIGH
        "MEDIUM" -> TodoPriority.MEDIUM
        "LOW" -> TodoPriority.LOW
        else -> null
    }

    companion object {
        const val TOOL_NAME = "todo_write"
    }
}
