package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.tool.AgentSessionContext
import com.mine.minechat.core.domain.tool.GOAL_TOOL_ID
import com.mine.minechat.core.domain.tool.GoalAccess
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.model.Goal
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * P5：goal_set / goal_complete 两个工具——模型自主设定与完成目标。
 *
 * 语义：
 * - `goal_set`：设一个目标；本轮跑完后如果模型不再调工具（收口），内核自动开下一轮继续，
 *   直到 `goal_complete` / 预算耗尽 / 用户停止。
 * - `goal_complete`：模型宣告目标完成；内核不再续跑。
 *
 * 同一会话同时最多一个 active goal；新一轮 `goal_set` 覆盖旧 goal。
 */
fun goalTools(goalAccess: GoalAccess): List<Tool> = listOf(GoalSetTool(goalAccess), GoalCompleteTool(goalAccess))

class GoalSetTool(private val access: GoalAccess) : Tool {

    override val definition = ToolDefinition(
        name = "goal_set",
        description = "设定一个目标：本轮结束后如果你还有没做完的事，系统会自动帮你开新一轮继续，" +
            "直到你调用 goal_complete 或达到轮次上限。适合需要跨多轮才能完成的长任务。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("text", buildJsonObject {
                    put("type", "string")
                    put("description", "目标描述（一句话；下一轮会作为输入回给你）")
                })
                put("max_turns", buildJsonObject {
                    put("type", "integer")
                    put("description", "最大自动续跑轮次（1..20，缺省 10）；超过即停止")
                })
            })
            put("required", buildJsonArray { add("text") })
        },
        source = ToolSource.LOCAL,
        group = GOAL_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject): ToolResultContent {
        val text = arguments["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (text.isEmpty()) return ToolResultContent("❌ goal_set 缺少 text 参数。", isError = true)
        val maxTurns = arguments["max_turns"]?.jsonPrimitive?.intOrNull?.coerceIn(1, 20) ?: 10
        val sessionId = currentCoroutineContext()[AgentSessionContext]?.sessionId
            ?: return ToolResultContent("❌ goal_set 缺少会话上下文。", isError = true)
        access.set(sessionId, Goal(text = text, maxTurns = maxTurns))
        return ToolResultContent("✅ 目标已设定（最多自动续跑 $maxTurns 轮）：$text\n" +
            "本轮结束后如有未完事项，系统会自动开下一轮。完成后请调用 goal_complete。")
    }
}

class GoalCompleteTool(private val access: GoalAccess) : Tool {

    override val definition = ToolDefinition(
        name = "goal_complete",
        description = "宣告当前目标已完成；系统不再自动开下一轮。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {})
        },
        source = ToolSource.LOCAL,
        group = GOAL_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject): ToolResultContent {
        val sessionId = currentCoroutineContext()[AgentSessionContext]?.sessionId
            ?: return ToolResultContent("❌ goal_complete 缺少会话上下文。", isError = true)
        val goal = access.get(sessionId)
            ?: return ToolResultContent("当前没有活跃目标，无需 complete。")
        access.set(sessionId, goal.copy(status = Goal.Status.COMPLETED))
        return ToolResultContent("✅ 目标已完成：${goal.text}")
    }
}
