package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.tool.TODO_TOOL_ID
import com.mine.mio.core.domain.tool.TodoListStore
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.model.TodoStatus
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// 任务清单读取工具 todo_read（对齐 ZCode TodoRead）：回读当前会话清单全文（含优先级），
// 纯读不落库；清单为空也如实回。渲染口径与 todo_write 结果一致（[x]/[>]/[ ]）。
class TodoReadTool(
    private val store: TodoListStore,
    private val selection: ChatSelection,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "读取当前会话的任务清单、状态和高优先级标记。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {})
        },
        source = ToolSource.LOCAL,
        group = TODO_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(
        arguments: JsonObject,
        call: com.mine.mio.core.domain.tool.ToolCallContext,
    ): ToolResultContent {
        val sessionId = call.sessionId.takeIf { it.isNotBlank() }
            ?: selection.selectedSessionId.value?.takeIf { it.isNotBlank() }
            ?: return ToolResultContent("❌ 任务清单缺少会话上下文（无选中会话）。", isError = true)
        val items = store.list(sessionId).value
        if (items.isEmpty()) return ToolResultContent("（任务清单为空）")
        val done = items.count { it.status == TodoStatus.COMPLETED }
        val doing = items.count { it.status == TodoStatus.IN_PROGRESS }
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
            val priority = if (item.priority == com.mine.mio.core.model.TodoPriority.HIGH) "（高）" else ""
            "$mark$priority ${item.text}"
        }
        val extra = buildList {
            if (doing > 0) add("$doing 进行中")
            if (skipped > 0) add("$skipped 已跳过")
            if (failed > 0) add("$failed 失败")
        }.joinToString(" · ")
        val extraText = if (extra.isNotEmpty()) " · $extra" else ""
        return ToolResultContent("当前任务清单（${items.size} 项 · $done 完成$extraText）\n$lines")
    }

    companion object {
        const val TOOL_NAME = "todo_read"
    }
}
