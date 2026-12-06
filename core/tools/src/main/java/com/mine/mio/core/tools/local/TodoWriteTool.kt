package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.tool.TODO_TOOL_ID
import com.mine.mio.core.domain.tool.TodoListStore
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.model.TodoItem
import com.mine.mio.core.model.TodoPriority
import com.mine.mio.core.model.TodoStatus
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import com.mine.mio.core.domain.coroutines.runSuspendCatching

// 整表校验通过后交给 TodoListStore 按会话保存；存储负责恢复与到期清理。
class TodoWriteTool(
    private val store: TodoListStore,
    private val selection: ChatSelection,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "维护当前会话的任务清单、状态和优先级。" +
            "每次提交完整清单，整表替换；支持多项同时 IN_PROGRESS（适配并行工具/子代理），状态含 PENDING/IN_PROGRESS/COMPLETED/SKIPPED/FAILED。" +
            "清单按会话保存，重启后可恢复未完成的清单。全部完成或跳过后保留 5 分钟，传空数组可立即清空。",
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
                                            put(
                                                "status",
                                                buildJsonObject {
                                                    put("type", "string")
                                                    put("enum", buildJsonArray {
                                                        add("PENDING"); add("IN_PROGRESS"); add("COMPLETED")
                                                        add("SKIPPED"); add("FAILED")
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
                                    put("required", buildJsonArray { add("content") })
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
        access = com.mine.mio.core.model.ToolAccess.WRITE,
    )

    override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent {
        val sessionId = call.sessionId.takeIf { it.isNotBlank() }
            ?: selection.selectedSessionId.value?.takeIf { it.isNotBlank() }
            ?: return ToolResultContent("❌ 任务清单缺少会话上下文（无选中会话）。", isError = true)
        val array = arguments["items"]?.let { runSuspendCatching { it.jsonArray }.getOrNull() }
            ?: return ToolResultContent("❌ items 必须是数组（[{content, status, priority}]）。", isError = true)
        val items = array.map { element ->
            val obj = runSuspendCatching { element.jsonObject }.getOrNull()
                ?: return ToolResultContent("❌ items 每项必须是对象（{content, status, priority}）。", isError = true)
            // content 新名优先，text 兼容旧名
            val text = (obj["content"] ?: obj["text"])?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (text.isEmpty()) return ToolResultContent("❌ 任务条目 content 不能为空。", isError = true)
            val rawStatus = obj["status"]?.jsonPrimitive?.contentOrNull
            val status = rawStatus.toTodoStatus()
                ?: return ToolResultContent("❌ 未知状态「$rawStatus」（只认 PENDING/IN_PROGRESS/COMPLETED/SKIPPED/FAILED）。", isError = true)
            val rawPriority = obj["priority"]?.jsonPrimitive?.contentOrNull
            val priority = rawPriority.toTodoPriority()
                ?: return ToolResultContent("❌ 未知优先级「$rawPriority」（只认 HIGH/MEDIUM/LOW）。", isError = true)
            TodoItem(text = text, status = status, priority = priority)
        }
        val doing = items.count { it.status == TodoStatus.IN_PROGRESS }
        store.replace(sessionId, items)
        if (items.isEmpty()) return ToolResultContent("✅ 任务清单已清空。")
        val done = items.count { it.status == TodoStatus.COMPLETED }
        val skipped = items.count { it.status == TodoStatus.SKIPPED }
        val failed = items.count { it.status == TodoStatus.FAILED }
        val lines = items.joinToString("\n") { item ->
            val mark = when (item.status) {
                TodoStatus.COMPLETED -> "[x]"
                TodoStatus.IN_PROGRESS -> "[>]"
                TodoStatus.PENDING -> "[ ]"
                TodoStatus.SKIPPED -> "[-]"
                TodoStatus.FAILED -> "[!]"
            }
            "$mark ${item.text}"
        }
        val extra = buildList {
            if (doing > 0) add("$doing 进行中")
            if (skipped > 0) add("$skipped 已跳过")
            if (failed > 0) add("$failed 失败")
        }.joinToString(" · ")
        val extraText = if (extra.isNotEmpty()) " · $extra" else ""
        return ToolResultContent("✅ 任务清单已更新（${items.size} 项 · $done 完成$extraText）\n$lines")
    }

    private fun String?.toTodoStatus(): TodoStatus? = when (this?.uppercase()) {
        null, "" -> TodoStatus.PENDING
        "PENDING" -> TodoStatus.PENDING
        "IN_PROGRESS" -> TodoStatus.IN_PROGRESS
        "COMPLETED" -> TodoStatus.COMPLETED
        "SKIPPED" -> TodoStatus.SKIPPED
        "FAILED" -> TodoStatus.FAILED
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
