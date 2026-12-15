package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.tool.GOAL_TOOL_ID
import com.mine.mio.core.domain.tool.GoalAccess
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.Goal
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// goal_set / goal_complete：模型自主设定与完成目标；goal_set 后收口即自动续轮，直到 goal_complete/预算耗尽/用户停止。
// 同一会话同时最多一个 active goal；新一轮 goal_set 覆盖旧 goal。
fun goalTools(goalAccess: GoalAccess): List<Tool> = listOf(GoalSetTool(goalAccess), GoalCompleteTool(goalAccess))

class GoalSetTool(private val access: GoalAccess) : Tool {

    override val definition = ToolDefinition(
        name = "goal_set",
        description = "设置或替换当前会话的自动续跑目标；每轮结束后继续，" +
            "直到调用 goal_complete、轮次用尽或用户停止。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("text", buildJsonObject {
                    put("type", "string")
                    put("description", "目标描述（一句话；下一轮会作为输入回给你）")
                })
                put("max_turns", buildJsonObject {
                    put("type", "integer")
                    put("description", "可选最大自动续跑轮次（0 或省略 = 不限，持续推演直到调用 goal_complete 或用户停止；传正整数则到达轮次上限停止）")
                })
            })
            put("required", buildJsonArray { add("text") })
        },
        source = ToolSource.LOCAL,
        group = GOAL_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val text = arguments["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (text.isEmpty()) return ToolResultContent("❌ goal_set 缺少 text 参数。", isError = true)
        val rawMax = arguments["max_turns"]?.jsonPrimitive?.intOrNull
        val maxTurns = if (rawMax == null || rawMax <= 0) 0 else rawMax
        val sessionId = call.sessionId.takeIf { it.isNotBlank() }
            ?: return ToolResultContent("❌ goal_set 缺少会话上下文。", isError = true)
        access.set(sessionId, Goal(text = text, maxTurns = maxTurns), call.context.continuation())
        val budgetLabel = if (maxTurns <= 0) "不限轮次，持续推演至完成" else "最多自动续跑 $maxTurns 轮"
        return ToolResultContent("✅ 目标已设定（$budgetLabel）：$text\n" +
            "目标保持活跃时，本轮结束后自动续跑。完成后调用 goal_complete。")
    }
}

class GoalCompleteTool(private val access: GoalAccess) : Tool {

    override val definition = ToolDefinition(
        name = "goal_complete",
        description = "将当前会话目标标记为完成，停止该目标的自动续跑。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {})
        },
        source = ToolSource.LOCAL,
        group = GOAL_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.WRITE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val sessionId = call.sessionId.takeIf { it.isNotBlank() }
            ?: return ToolResultContent("❌ goal_complete 缺少会话上下文。", isError = true)
        val goal = access.get(sessionId)
            ?: return ToolResultContent("当前没有活跃目标，无需 complete。")
        if (!access.compareAndSet(sessionId, goal, goal.copy(status = Goal.Status.COMPLETED))) {
            return ToolResultContent("当前目标已变更，请重新确认后再完成。", isError = true)
        }
        return ToolResultContent("✅ 目标已完成：${goal.text}")
    }
}
